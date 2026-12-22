import { afterEach, describe, expect, it, vi } from "vitest";
import { CHAVE_ROTAS_BRT, CHAVE_TABELA_KV, type RotasBrt, type TabelaRotas } from "../src/base-nova";
import worker from "../src/index";
import { ColetorIts, urlBrtIts, urlFrotaIts, type DependenciasIts } from "../src/its-fonte";
import type { ResultadoFonte, Veiculo } from "../src/vehicle-parser";
import { coordenadorFalso } from "./coordenador-falso";
import { arquivoGtfsRt } from "./gtfs-rt-amostra";
import { decodificarGtfsRt } from "../src/gtfs-rt";
import { agruparGtfsRt } from "../src/gtfs-rt-agrupado";

const AGORA = Date.parse("2026-11-04T14:00:30Z");
const TABELA: TabelaRotas = { rotas: { R1: "A1", R2: "B2" }, andando: ["A1"], lidaEm: AGORA };

function onibus(linha: string): Veiculo {
  return {
    prefixo: "NOVO", latitude: -22.9, longitude: -43.2, velocidadeKmh: 10, timestampMs: AGORA - 5_000,
    linhaCodigo: linha, sentido: "I", direcaoGraus: null, fonte: "SPPO"
  };
}

// Cache da Worker e por URL: cada teste pede uma linha que nunca foi pedida.
const linhaNova = () => `T${Math.random().toString(36).slice(2, 9).toUpperCase()}`;
const contexto = () => ({ waitUntil: vi.fn() }) as unknown as ExecutionContext;

function montar(opcoes: {
  base?: (codigos: string[]) => Promise<ResultadoFonte>;
  kv?: TabelaRotas | null;
  lerTabela?: () => Promise<TabelaRotas | null>;
  estadoFontes?: () => Promise<unknown>;
}) {
  const consultarBaseNova = vi.fn(opcoes.base ?? (async (codigos: string[]) => ({ fonte: "SPPO" as const, veiculos: codigos.map(onibus), falhas: [] })));
  const env = {
    ITS_POR_LINHA: "desligada",
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    UPSTREAM_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    UPSTREAM_COORDINATOR: {
      // Os onibus so usam este objeto; qualquer outro nome quebra o teste.
      getByName: (nome: string) => nome === "prefeitura/atual"
        ? { consultarBaseNova, lerTabela: opcoes.lerTabela ?? (async () => TABELA), estadoFontes: opcoes.estadoFontes ?? (async () => ({ gtfsRt: null, tabela: null, its: null })) }
        : undefined
    },
    CATALOG_STORE: {
      get: vi.fn(async (chaveKv: string) => (chaveKv === CHAVE_TABELA_KV ? opcoes.kv ?? null : null))
    }
  } as unknown as Env;
  return { env, consultarBaseNova };
}

async function veiculos(linha: string, env: Env) {
  const resposta = await worker.fetch(new Request(`https://worker/veiculos?sppo=${linha}`), env, contexto());
  return await resposta.json() as { veiculos: Veiculo[]; falhas: string[]; avisos: string[] };
}

describe("/veiculos dos onibus", () => {
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); vi.restoreAllMocks(); });

  it("usa a base GTFS-RT + ITS e nada mais", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const baixar = vi.fn();
    vi.stubGlobal("fetch", baixar);
    const { env } = montar({});
    expect((await veiculos(linhaNova(), env)).veiculos.map((v) => v.prefixo)).toEqual(["NOVO"]);
    expect(baixar).not.toHaveBeenCalled();
  });

  it("objeto fora do ar: le o GTFS-RT direto, com a tabela do KV, e avisa", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const tabela = { ...TABELA, rotas: { R9: linha } };
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 20, { id: "D1", rota: "R9" }, { id: "D2", rota: "OUTRA" });
    vi.stubGlobal("fetch", vi.fn(async () => new Response(bytes)));
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
    const { env } = montar({ base: async () => { throw new Error("cota"); }, kv: tabela });
    const resposta = await veiculos(linha, env);
    expect(resposta.veiculos.map((v) => v.prefixo)).toEqual(["D1"]);
    expect(resposta.avisos.join()).toMatch(/GTFS-RT direto/);
  });

  it("objeto fora com o cache cheio: nao le o KV nem baixa o GTFS-RT", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 20, { id: "D1", rota: "R9" });
    const texto = agruparGtfsRt(decodificarGtfsRt(bytes), { R9: linha }, AGORA);
    const baixar = vi.fn(async () => new Response("nao devia baixar", { status: 500 }));
    vi.stubGlobal("fetch", baixar);
    vi.spyOn(caches.default, "match").mockImplementation(async (pedido) =>
      String((pedido as Request).url ?? pedido).includes("/gtfs-rt/onibus/agrupado/") ? new Response(texto) : undefined);
    const { env } = montar({ base: async () => { throw new Error("cota"); }, kv: null });
    const resposta = await veiculos(linha, env);
    expect(resposta.veiculos.map((v) => v.prefixo)).toEqual(["D1"]);
    expect(baixar).not.toHaveBeenCalled();
    expect(env.CATALOG_STORE.get).not.toHaveBeenCalled();
  });

  it("objeto fora: observadoEm e a hora em que o GTFS-RT foi lido, nao a da resposta", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 20, { id: "D1", rota: "R9" });
    const texto = agruparGtfsRt(decodificarGtfsRt(bytes), { R9: linha }, AGORA - 25_000);
    vi.spyOn(caches.default, "match").mockImplementation(async (pedido) =>
      String((pedido as Request).url ?? pedido).includes("/gtfs-rt/onibus/agrupado/") ? new Response(texto) : undefined);
    const { env } = montar({ base: async () => { throw new Error("cota"); } });
    const resposta = await worker.fetch(new Request(`https://worker/veiculos?sppo=${linha}`), env, contexto());
    const { statusFontes } = await resposta.json() as { statusFontes: Record<string, { observadoEm: number }> };
    expect(statusFontes.SPPO.observadoEm).toBe(AGORA - 25_000);
  });

  it("objeto fora e arquivo parado na origem: falha, em vez de frota congelada", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 6 * 60, { id: "D1", rota: "R9" });
    vi.stubGlobal("fetch", vi.fn(async () => new Response(bytes)));
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
    const { env } = montar({ base: async () => { throw new Error("cota"); }, kv: { ...TABELA, rotas: { R9: linha } } });
    const resposta = await veiculos(linha, env);
    expect(resposta.veiculos).toEqual([]);
    expect(resposta.falhas[0]).toMatch(/parado na origem/);
  });

  it("objeto fora e sem tabela no KV: falha explicita, nada de frota errada", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const { env } = montar({ base: async () => { throw new Error("cota"); }, kv: null });
    const { falhas, veiculos: lista } = await veiculos(linhaNova(), env);
    expect(lista).toEqual([]);
    expect(falhas[0]).toMatch(/tabela de rotas/);
  });
});

describe("/veiculos com FONTE_BRT", () => {
  afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); });

  function ambienteBrt(chave: string, corpoLegado: { status: number; corpo: string }, resposta: ResultadoFonte) {
    const falso = coordenadorFalso(vi.fn().mockResolvedValue(corpoLegado));
    const consultarBrtIts = vi.fn(async () => resposta);
    const env = {
      FONTE_BRT: chave,
      REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
      UPSTREAM_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
      UPSTREAM_COORDINATOR: { getByName: (nome: string) => (nome === "prefeitura/atual" ? { consultarBrtIts } : falso.getByName(nome)) },
      CATALOG_STORE: { get: vi.fn().mockResolvedValue(null) }
    } as unknown as Env;
    return { env, consultarBrtIts };
  }
  const carro = (linha: string): Veiculo => ({ ...onibus(linha), prefixo: "ITS", fonte: "BRT", sentido: "ida" });
  const legado = (linha: string) => ({ status: 200, corpo: JSON.stringify({ veiculos: [{
    codigo: "VELHO", linha, latitude: -22.9, longitude: -43.3, velocidade: 30, ignicao: 1, dataHora: AGORA - 10_000, sentido: "ida", trajeto: "", direcao: 10
  }] }) });
  const consultar = async (linha: string, env: Env) => {
    const resposta = await worker.fetch(new Request(`https://worker/veiculos?brt=${linha}`), env, contexto());
    return await resposta.json() as { veiculos: Veiculo[]; falhas: string[] };
  };

  it("legado no ar nao chama a ITS", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = String(Math.floor(Math.random() * 90_000) + 10_000);
    const { env, consultarBrtIts } = ambienteBrt("legado", legado(linha), { fonte: "BRT", veiculos: [carro(linha)], falhas: [] });
    expect((await consultar(linha, env)).veiculos.map((v) => v.prefixo)).toEqual(["VELHO"]);
    expect(consultarBrtIts).not.toHaveBeenCalled();
  });

  it("legado fora troca para a ITS", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = String(Math.floor(Math.random() * 90_000) + 10_000);
    const { env } = ambienteBrt("legado", { status: 500, corpo: "fora" }, { fonte: "BRT", veiculos: [carro(linha)], falhas: [] });
    expect((await consultar(linha, env)).veiculos.map((v) => v.prefixo)).toEqual(["ITS"]);
  });

  it("nova vai direto a ITS", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = String(Math.floor(Math.random() * 90_000) + 10_000);
    const { env } = ambienteBrt("nova", legado(linha), { fonte: "BRT", veiculos: [carro(linha)], falhas: [] });
    expect((await consultar(linha, env)).veiculos.map((v) => v.prefixo)).toEqual(["ITS"]);
  });
});

describe("/veiculos?brt com o objeto fora do ar", () => {
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); vi.restoreAllMocks(); });
  const DIA = 24 * 60 * 60_000;

  async function consultar(consulta: string, rotas: RotasBrt | null) {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 20, { id: "C1", rota: "R51", direcao: 1 }, { id: "C2", rota: "R60" }, { id: "C3", rota: "SEM" });
    const baixar = vi.fn<typeof fetch>(async () => new Response(bytes));
    vi.stubGlobal("fetch", baixar);
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
    const env = {
      FONTE_BRT: "nova",
      REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
      UPSTREAM_COORDINATOR: { getByName: () => ({ consultarBrtIts: async () => { throw new Error("cota"); } }) },
      CATALOG_STORE: { get: vi.fn(async (chave: string) => (chave === CHAVE_ROTAS_BRT ? rotas : null)) }
    } as unknown as Env;
    const resposta = await worker.fetch(new Request(`https://worker/veiculos?brt=${consulta}`), env, contexto());
    return { baixar, corpo: await resposta.json() as { veiculos: Veiculo[]; falhas: string[]; avisos: string[]; statusFontes: Record<string, { estado: string }> } };
  }
  const rotas: RotasBrt = { v: 1, rotas: { R51: { linha: "51", em: AGORA - DIA }, R60: { linha: "60", em: AGORA - 8 * DIA } } };

  it("le o GTFS-RT do BRT direto, com as rotas do KV ainda validas", async () => {
    const { baixar, corpo } = await consultar("all", rotas);
    expect(String(baixar.mock.calls[0][0])).toContain("/gtfs/realtime/brt/");
    expect(corpo.falhas).toEqual([]);
    expect(corpo.avisos.join()).toMatch(/GTFS-RT direto/);
    expect(corpo.statusFontes.BRT.estado).toBe("stale");
    expect(corpo.veiculos.map((v) => [v.prefixo, v.linhaCodigo, v.sentido, v.fonte])).toEqual([["C1", "51", "volta", "BRT"]]);
  });

  it("filtra as linhas pedidas", async () => {
    expect((await consultar("60,99", rotas)).corpo.veiculos).toEqual([]);
    expect((await consultar("51", rotas)).corpo.veiculos).toHaveLength(1);
  });

  it("sem rotas validas no KV, falha explicita e nem baixa o arquivo", async () => {
    const { baixar, corpo } = await consultar("all", null);
    expect(corpo.falhas[0]).toMatch(/BRT: tabela de rotas/);
    expect(baixar).not.toHaveBeenCalled();
  });
});

describe("/sppo/servicos", () => {
  const pedir = (env: Env) => worker.fetch(new Request("https://worker/sppo/servicos"), env, contexto());

  it("publica a tabela da ITS com cache de uma hora", async () => {
    const resposta = await pedir(montar({}).env);
    expect(resposta.headers.get("Cache-Control")).toBe("public, max-age=3600");
    expect(await resposta.json()).toEqual({ observadoEm: AGORA, servicos: { A1: ["R1"], B2: ["R2"] } });
  });

  it("sem tabela ou com o objeto fora, 503 com prazo para tentar de novo", async () => {
    for (const lerTabela of [async () => null, async () => { throw new Error("cota"); }]) {
      const resposta = await pedir(montar({ lerTabela }).env);
      expect(resposta.status).toBe(503);
      expect(resposta.headers.get("Retry-After")).toBe("300");
    }
  });
});

describe("ColetorIts: extras da base nova", () => {
  function coletor(buscar: DependenciasIts["buscar"]) {
    const relogio = { agora: Date.parse("2026-11-04T14:00:20Z") };
    const c = new ColetorIts({
      agora: () => relogio.agora,
      buscar,
      agendar: async () => undefined,
      manterVivo: () => undefined,
      dormir: async () => undefined,
      prazoDaResposta: () => new Promise(() => undefined),
      permitido: async () => true,
      lerUso: async () => undefined,
      gravarUso: async () => undefined,
      registrar: () => undefined
    });
    return { c, relogio };
  }

  it("chamada avulsa passa prazo e limite, e falha vira null", async () => {
    const buscar = vi.fn(async () => "corpo");
    const { c } = coletor(buscar);
    expect(await c.chamadaAvulsa("u", 30_000, 99)).toBe("corpo");
    expect(buscar).toHaveBeenCalledWith("u", 30_000, 99);
    buscar.mockRejectedValueOnce(new Error("x"));
    expect(await c.chamadaAvulsa("u", 30_000, 99)).toBeNull();
  });

  it("chamada avulsa obedece a parada depois de falhas seguidas", async () => {
    const buscar = vi.fn(async () => { throw new Error("x"); });
    const { c } = coletor(buscar);
    for (let i = 0; i < 3; i++) await c.chamadaAvulsa("u", 1, 1);
    expect(buscar).toHaveBeenCalledTimes(3);
    expect(await c.chamadaAvulsa("u", 1, 1)).toBeNull();
    expect(buscar).toHaveBeenCalledTimes(3);
  });

  it("linha prioritaria entra antes no rodizio", async () => {
    const lidas: string[] = [];
    const buscar = vi.fn(async (url: string) => {
      lidas.push(new URL(url).searchParams.get("servico") ?? "");
      return JSON.stringify({ data: [] });
    });
    const { c } = coletor(buscar);
    const pedidas = Array.from({ length: 16 }, (_, i) => `L${i}`);
    await c.consultar(pedidas);
    lidas.length = 0;
    c.priorizar(["L15"], ["L15"]);
    await c.ciclo();
    expect(lidas[0]).toBe("L15");
  });

  it("a consulta de um usuario nao tira a prioridade da linha de outro", async () => {
    const lidas: string[] = [];
    const buscar = vi.fn(async (url: string) => {
      lidas.push(new URL(url).searchParams.get("servico") ?? "");
      return JSON.stringify({ data: [] });
    });
    const { c } = coletor(buscar);
    await c.consultar(Array.from({ length: 16 }, (_, i) => `L${i}`));
    c.priorizar(["L14", "L15"], ["L14", "L15"]);
    c.priorizar(["L1", "L2"], []);
    c.priorizar(["L14"], []);
    lidas.length = 0;
    await c.ciclo();
    expect(lidas[0]).toBe("L15");
    expect(lidas).not.toContain("L14");
  });

  it("monta a pagina da frota sem filtro de linha", () => {
    const url = new URL(urlFrotaIts(AGORA, "abc"));
    expect(url.searchParams.get("cursor")).toBe("abc");
    expect(url.searchParams.has("servico")).toBe(false);
    expect(url.searchParams.get("minuto_utc")).toBe("2026-11-04T14:00:00Z");
  });

  it("le o BRT sempre do minuto corrente, mesmo antes do segundo 20", () => {
    const minuto = (agora: number) => new URL(urlBrtIts(agora)).searchParams.get("minuto_utc");
    expect(minuto(Date.parse("2026-11-12T19:14:05Z"))).toBe("2026-11-12T19:14:00Z");
    expect(minuto(Date.parse("2026-11-12T19:14:45Z"))).toBe("2026-11-12T19:14:00Z");
    expect(new URL(urlBrtIts(AGORA)).searchParams.get("modo")).toBe("brt");
  });
});

describe("/diag/fontes", () => {
  afterEach(() => { vi.useRealTimers(); });
  const diag = async (consulta: string, env: Env) => {
    const resposta = await worker.fetch(new Request(`https://worker/diag/fontes?${consulta}`), env, contexto());
    return { status: resposta.status, corpo: await resposta.json() as Record<string, any> };
  };

  it("devolve a base das linhas pedidas, com as chaves e o estado", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const { env, consultarBaseNova } = montar({});
    const { status, corpo } = await diag(`sppo=${linha}&legado=1`, env);
    expect(status).toBe(200);
    expect(consultarBaseNova).toHaveBeenCalledWith([linha]);
    expect(corpo).not.toHaveProperty("legado");
    expect(corpo.nova.veiculos.map((v: { prefixo: string }) => v.prefixo)).toEqual(["NOVO"]);
    expect(corpo.estado).toEqual({ gtfsRt: null, tabela: null, its: null });
  });

  it("le o estado so depois das coletas, para o objeto frio nao parecer sem GTFS-RT", async () => {
    let coletou = false;
    const { env } = montar({
      base: async (codigos) => {
        await new Promise((seguir) => setTimeout(seguir, 5));
        coletou = true;
        return { fonte: "SPPO", veiculos: codigos.map(onibus), falhas: [] };
      },
      estadoFontes: async () => ({ gtfsRt: coletou ? { obtidaEm: 1, maisNovoMs: 1, onibus: 1 } : null, tabela: null, its: null })
    });
    const { corpo } = await diag("sppo=371", env);
    expect(corpo.estado.gtfsRt).not.toBeNull();
  });

  it("direto=1 roda so o recurso de emergencia, sem a SPPO e sem o objeto", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const linha = linhaNova();
    const bytes = arquivoGtfsRt(Math.floor(AGORA / 1_000) - 20, { id: "D1", rota: "R9" }, { id: "D2", rota: "OUTRA" });
    vi.stubGlobal("fetch", vi.fn(async () => new Response(bytes)));
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
    try {
      const { env, consultarBaseNova } = montar({ kv: { ...TABELA, rotas: { R9: linha } } });
      const { status, corpo } = await diag(`sppo=${linha}&direto=1`, env);
      expect(status).toBe(200);
      expect(corpo.direto.veiculos.map((v: { prefixo: string }) => v.prefixo)).toEqual(["D1"]);
      expect(corpo.direto.avisos.join()).toMatch(/GTFS-RT direto/);
      expect(consultarBaseNova).not.toHaveBeenCalled();
    } finally {
      vi.unstubAllGlobals();
      vi.restoreAllMocks();
    }
  });

  it("recusa consulta sem linha ou com linhas demais", async () => {
    const { env } = montar({});
    expect((await diag("sppo=", env)).status).toBe(400);
    expect((await diag(`sppo=${Array.from({ length: 11 }, (_, i) => `L${i}`).join(",")}`, env)).status).toBe(400);
  });
});
