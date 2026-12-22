/** Rotas /veiculos, /diag/fontes e a compatibilidade antiga. */
import { colherBaseNova, colherBrtComTroca, gtfsRtDireto } from "./coleta-prefeitura";
import { mensagemErro, respostaJson, type SegundoPlano } from "./comum";
import { colherFontePrivada } from "./fonte-privada";
import { CLIENT_ID_HEADER, validarSelecao } from "./selection";
import { type EstadoFonte, type ResultadoFonte, type Veiculo } from "./vehicle-parser";

const TTL_RESPOSTA = 10;

export async function rotaVeiculos(url: URL, env: Env, ctx: ExecutionContext): Promise<Response> {
  let selecao: ReturnType<typeof validarSelecao>;
  try {
    selecao = validarSelecao(url.searchParams);
  } catch (erro) {
    return respostaJson({ erro: mensagemErro(erro) }, 400);
  }

  const chave = new Request(`https://cache.riobus.local/veiculos?${selecao.canonica}`);
  const cache = caches.default;
  const hit = await cache.match(chave);

  const fontes = [
    ...(selecao.sppo.length > 0 ? ["SPPO"] : []),
    ...(selecao.brtTodos || selecao.brt.length > 0 ? ["BRT"] : []),
    ...(selecao.detro.length > 0 ? ["DETRO"] : [])
  ];
  const chamadasPlanejadas = (selecao.sppo.length > 0 ? 1 : 0) +
    (selecao.brtTodos || selecao.brt.length > 0 ? 1 : 0);
  console.log(JSON.stringify({
    evento: "veiculos_consultados",
    cache: hit ? "hit" : "miss",
    fontes,
    chamadasPlanejadas
  }));
  if (hit) {
    return hit;
  }

  const tarefas: Promise<ResultadoFonte>[] = [];
  const segundoPlano = (tarefa: Promise<unknown>) => ctx.waitUntil(tarefa);
  if (selecao.sppo.length > 0) tarefas.push(colherBaseNova(selecao.sppo, env, segundoPlano));
  if (selecao.brtTodos || selecao.brt.length > 0) {
    tarefas.push(colherBrtComTroca(selecao.brtTodos ? null : selecao.brt, env, segundoPlano));
  }
  if (selecao.detro.length > 0) tarefas.push(colherFontePrivada());

  const resultados = await Promise.all(tarefas);
  const falhas = resultados.flatMap((resultado) => resultado.falhas);
  if (resultados.length > 0 && falhas.length > 0 && falhas.every((falha) => /limite upstream atingido/i.test(falha))) {
    return respostaJson({ erro: "limite temporario atingido" }, 429, 0, { "Retry-After": "60" });
  }
  for (const resultado of resultados) {
    console.log(JSON.stringify({
      evento: "fonte_veiculos_resultado",
      fonte: resultado.fonte,
      estado: statusFonte(resultado).estado,
      veiculos: resultado.veiculos.length,
      falhas: resultado.falhas.length,
      duracaoMs: resultado.duracaoMs ?? null,
      observadoEm: resultado.observadoEm ?? null,
      linhas: contarVeiculosPorLinha(
        resultado.veiculos,
        resultado.fonte === "SPPO" ? selecao.sppo
          : resultado.fonte === "BRT" ? selecao.brt
          : selecao.detro.map((item) => item.codigo)
      )
    }));
  }

  const resposta = respostaJson(montarRespostaVeiculos(resultados, Date.now()), 200, TTL_RESPOSTA);
  ctx.waitUntil(cache.put(chave, resposta.clone()));
  return resposta;
}

/**
 * Corpo de `/veiculos`. O app consome exatamente este formato; o teste de contrato
 * compara a saída com `test/fixtures/contrato-veiculos-v1.json`, que o app também lê.
 */
export function montarRespostaVeiculos(resultados: ResultadoFonte[], geradoEm: number) {
  const avisos = resultados.flatMap((resultado) => resultado.avisos ?? []).concat(resultados
    .filter((resultado) => statusFonte(resultado).estado === "stale" && (resultado.avisos?.length ?? 0) === 0)
    .map((resultado) => `${resultado.fonte}: usando ultimo snapshot valido`));
  return {
    schemaVersion: 1,
    veiculos: resultados.flatMap((resultado) => resultado.veiculos),
    falhas: resultados.flatMap((resultado) => resultado.falhas),
    avisos,
    statusFontes: Object.fromEntries(resultados.map((resultado) => [resultado.fonte, statusFonte(resultado)])),
    geradoEm
  };
}

export type StatusFonteResposta = {
  ok: boolean;
  estado: EstadoFonte;
  veiculos: number;
  falhas: number;
  observadoEm: number | null;
  dadosEm: number | null;
};

export function statusFonte(resultado: ResultadoFonte): StatusFonteResposta {
  const estado: EstadoFonte = resultado.estado ?? (
    resultado.falhas.length > 0 ? "error" : resultado.veiculos.length === 0 ? "empty" : "fresh"
  );
  const timestampsGps = resultado.veiculos
    .map((veiculo) => veiculo.timestampMs)
    .filter((timestamp) => Number.isFinite(timestamp) && timestamp > 0);
  return {
    ok: estado !== "error",
    estado,
    veiculos: resultado.veiculos.length,
    falhas: resultado.falhas.length,
    observadoEm: resultado.observadoEm ?? null,
    dadosEm: timestampsGps.length > 0 ? Math.max(...timestampsGps) : null
  };
}

export function contarVeiculosPorLinha(
  veiculos: Veiculo[],
  linhasSolicitadas: string[] = []
): Record<string, number> {
  const contagens: Record<string, number> = Object.fromEntries(
    linhasSolicitadas.map((linha) => [linha, 0])
  );
  for (const veiculo of veiculos) {
    contagens[veiculo.linhaCodigo] = (contagens[veiculo.linhaCodigo] ?? 0) + 1;
  }
  return contagens;
}

export const CABECALHOS_LEGADOS = {
  Deprecation: "true",
  Sunset: "Wed, 30 Jun 2027 23:59:59 GMT",
  Link: "</veiculos>; rel=\"successor-version\"",
  "Access-Control-Allow-Origin": "*"
};

/**
 * Sinal de uso do contrato legado, para a decisao de remove-lo deixar de ser
 * palpite. O `Sunset` esta declarado desde sempre, mas esta rota nunca registrou
 * nada — entao nao havia como saber se ainda ha cliente do outro lado.
 *
 * Registra so o que responde a pergunta e nao amplia o que ja e coletado:
 * qual forma do parametro, se pediu `slim`, quantas linhas, e se o chamador
 * manda o cabecalho de instalacao (APK novo) ou nao (APK antigo). Nenhum
 * identificador vai para o log.
 */
export function sinalUsoLegado(url: URL, request: Request | null, linhas: number) {
  const parametro = url.searchParams.has("lines") ? "lines"
    : url.searchParams.has("linha") ? "linha"
    : "nenhum";
  return {
    evento: "legado_consultado",
    parametro,
    slim: url.searchParams.get("slim") === "1",
    linhas,
    // Presenca do cabecalho, nao o valor: distingue APK novo de antigo sem
    // registrar quem e.
    clienteNovo: request?.headers.get(CLIENT_ID_HEADER) != null
  };
}

export async function rotaCompatibilidadeAntiga(
  url: URL,
  env: Env,
  ctx: ExecutionContext,
  request: Request | null = null
): Promise<Response> {
  const linhas = (url.searchParams.get("lines") ?? url.searchParams.get("linha") ?? "")
    .split(",").map((item) => item.trim()).filter(Boolean);
  console.log(JSON.stringify(sinalUsoLegado(url, request, linhas.length)));
  if (linhas.length === 0) {
    return respostaJson({ status: "ok", message: "Use ?linha=XXX ou ?lines=XXX,YYY", successor: "/veiculos?sppo=XXX" }, 200, 0, CABECALHOS_LEGADOS);
  }
  const atual = await rotaVeiculos(new URL(`https://worker.local/veiculos?sppo=${encodeURIComponent(linhas.join(","))}`), env, ctx);
  if (!atual.ok) {
    return new Response(atual.body, { status: atual.status, headers: { ...Object.fromEntries(atual.headers), ...CABECALHOS_LEGADOS } });
  }
  const corpo = await atual.json() as { veiculos?: Array<Veiculo> };
  const slim = url.searchParams.get("slim") === "1";
  const legado = (corpo.veiculos ?? []).map((veiculo) => slim ? ({
    ordem: veiculo.prefixo, linha: veiculo.linhaCodigo, latitude: veiculo.latitude, longitude: veiculo.longitude
  }) : ({
    ordem: veiculo.prefixo, linha: veiculo.linhaCodigo, latitude: veiculo.latitude, longitude: veiculo.longitude,
    velocidade: veiculo.velocidadeKmh, datahora: veiculo.timestampMs
  }));
  return respostaJson(legado, 200, 5, { ...CABECALHOS_LEGADOS, "X-Slim-Mode": slim ? "1" : "0" });
}

const MAX_LINHAS_DIAG_FONTES = 10;

/**
 * O que a base dos onibus responde para as linhas pedidas, com carimbos e contagens de cada
 * fonte. So dados que `/veiculos` ja publica; o monitor e o bot leem daqui.
 */
export async function rotaDiagFontes(url: URL, env: Env, ctx: ExecutionContext): Promise<Response> {
  const codigos = [...new Set((url.searchParams.get("sppo") ?? "").split(",").map((codigo) => codigo.trim().toUpperCase())
    .filter((codigo) => /^[A-Z0-9._/-]{1,24}$/.test(codigo)))];
  if (codigos.length === 0 || codigos.length > MAX_LINHAS_DIAG_FONTES) {
    return respostaJson({ erro: `informe de 1 a ${MAX_LINHAS_DIAG_FONTES} linhas em sppo=` }, 400);
  }
  const segundoPlano = (tarefa: Promise<unknown>) => ctx.waitUntil(tarefa);
  if (url.searchParams.get("direto") === "1") return rotaDiagDireto(codigos, env, segundoPlano);
  const objeto = env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual");
  const nova = await colherBaseNova(codigos, env, segundoPlano);
  // Depois das coletas: com o objeto frio (deploy, despejo), a foto do GTFS-RT so existe
  // depois da primeira leitura, e o monitor acusaria falha a toa.
  const estado = await Promise.resolve(objeto.estadoFontes()).catch((erro: unknown) => ({ erro: mensagemErro(erro) }));
  return respostaJson({
    schemaVersion: 1,
    geradoEm: Date.now(),
    chaves: { FONTE_BRT: env.FONTE_BRT, ITS_POR_LINHA: env.ITS_POR_LINHA },
    linhas: codigos,
    nova: visaoDiag(nova),
    estado
  });
}

function visaoDiag(resultado: ResultadoFonte) {
  return {
    estado: statusFonte(resultado).estado,
    falhas: resultado.falhas,
    avisos: resultado.avisos ?? [],
    observadoEm: resultado.observadoEm ?? null,
    duracaoMs: resultado.duracaoMs ?? null,
    veiculos: resultado.veiculos.map((veiculo) => ({
      prefixo: veiculo.prefixo, linha: veiculo.linhaCodigo, timestampMs: veiculo.timestampMs,
      latitude: veiculo.latitude, longitude: veiculo.longitude, sentido: veiculo.sentido ?? null
    }))
  };
}

/**
 * `/diag/fontes?direto=1`: so o recurso de emergencia (GTFS-RT lido no Worker, tabela do KV),
 * sem a fonte atual e sem o objeto, para medir a CPU dele isolada no `wrangler tail`. Tambem e
 * o GTFS-RT sem a ITS. Mesmo cache de 30 s do recurso real.
 */
async function rotaDiagDireto(codigos: string[], env: Env, segundoPlano: SegundoPlano): Promise<Response> {
  const comecouEm = Date.now();
  const direto = await gtfsRtDireto(codigos, env, comecouEm, segundoPlano)
    .catch((erro: unknown): ResultadoFonte => ({ fonte: "SPPO", veiculos: [], falhas: [`SPPO: ${mensagemErro(erro)}`], estado: "error", duracaoMs: Date.now() - comecouEm }));
  return respostaJson({ schemaVersion: 1, geradoEm: Date.now(), linhas: codigos, direto: visaoDiag(direto) });
}
