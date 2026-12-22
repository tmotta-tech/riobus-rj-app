import { resultadoJson } from "./json-framing";

export type Fonte = "SPPO" | "BRT" | "DETRO";
export type EstadoFonte = "fresh" | "empty" | "stale" | "error";

export type Veiculo = {
  prefixo: string;
  latitude: number;
  longitude: number;
  velocidadeKmh: number | null;
  timestampMs: number;
  linhaCodigo: string;
  rotaId?: number;
  linhaNome?: string | null;
  sentido?: string | null;
  direcaoGraus?: number | null;
  fonte: Fonte;
  /** SPPO publicado com atraso pela origem: posicao velha, mas o onibus esta em servico. */
  atrasado?: boolean;
};

export type ResultadoFonte = {
  fonte: Fonte;
  veiculos: Veiculo[];
  falhas: string[];
  avisos?: string[];
  estado?: EstadoFonte;
  observadoEm?: number;
  duracaoMs?: number;
  /** A origem respondeu sem nenhum onibus, em qualquer linha. Usado pela troca de fonte. */
  frotaVazia?: boolean;
};

/** Idade maxima do ultimo sinal BRT. A frota desligada repete o ultimo `dataHora` por horas. */
export const MAX_IDADE_GPS_BRT_MS = 10 * 60_000;
/**
 * Mais a frente do que isto nao e posicao nova, e relogio errado. Em 02/11/2026 um
 * carro da linha 22 vinha ~3 h adiantado; rodando, ele passava pelos filtros e
 * reprovava o BRT inteiro no monitor. Mesma tolerancia do app (ObservacaoPolicy).
 */
const FUTURO_TOLERAVEL_BRT_MS = 2 * 60_000;

/**
 * Idade maxima do GPS de um onibus que a origem publica com atraso. Em 14/10/2026
 * o consorcio C inteiro e a faixa D13xxx (~1.000 onibus, 28% da frota) chegavam
 * com o GPS de 7 a 9 min atras e o `datetime_servidor` de 4 a 5,5 min atras —
 * nunca entram na janela de 90 s e o corte de 5 min os descartaria.
 */
// 30 min, o mesmo limite de inatividade do app: em 14/10/2026 o C47888 (380)
// chegou a ter o GPS de 14 a 16 min atras e sumia com o teto de 15 min.
export const MAX_IDADE_GPS_SPPO_ATRASADO_MS = 30 * 60_000;

/**
 * GPS mais velho que isto, num onibus que a origem ainda esta publicando, sai
 * marcado `atrasado`. A frota em dia chega com 30 a 90 s; em 14/10/2026 o atraso
 * da parte atrasada variou de 9 para 4 min no mesmo dia e passou a cair dentro
 * da janela atual.
 */
export const LIMIAR_ATRASO_SPPO_MS = 2 * 60_000;

function registroSppo(item: JsonRecord, ordemPayload: number): RegistroSppo | null {
  const linhaOriginal = texto(item.servico).trim() || texto(item.linha).trim();
  const prefixo = (texto(item.id_veiculo) || texto(item.ordem)).trim();
  if (!linhaOriginal || !prefixo) return null;
  const timestampGpsMs = timestampSppo(item.datetime) ?? timestampSppo(item.datahora);
  const timestampAuxiliarMs = maiorTimestampSppo(
    timestampSppo(item.datetime_envio), timestampSppo(item.datahoraenvio),
    timestampSppo(item.datetime_servidor), timestampSppo(item.datahoraservidor)
  );
  return {
    prefixo,
    linhaCodigo: linhaOriginal,
    latitude: numeroFlex(item.latitude),
    longitude: numeroFlex(item.longitude),
    velocidadeKmh: numeroFlex(item.velocidade),
    timestampMs: timestampGpsMs ?? timestampAuxiliarMs ?? 0,
    timestampGpsMs,
    timestampAuxiliarMs,
    ordemPayload,
    sentido: texto(item.sentido).trim() || null,
    direcaoGraus: numeroFlex(item.direcao)
  };
}

function veiculoSppo(registro: RegistroSppo): Veiculo {
  return {
    prefixo: registro.prefixo, latitude: registro.latitude!, longitude: registro.longitude!,
    velocidadeKmh: registro.velocidadeKmh, timestampMs: registro.timestampMs,
    linhaCodigo: registro.linhaCodigo, sentido: registro.sentido,
    direcaoGraus: registro.direcaoGraus, fonte: "SPPO"
  };
}

/** A ITS escreve o sentido por extenso; o app so conhece as letras da SPPO. */
const SENTIDO_ITS: Record<string, string> = { ida: "I", volta: "V", circular: "C" };

/**
 * Fornecedores que a ITS nao conseguiu ler nesta resposta. Em 12/12/2026 o campo vinha
 * como `{"conecta":"ok","zirix":"ok"}`: so "ok" conta como coleta completa. Sem o campo
 * (API em beta), nao ha o que afirmar e a lista volta vazia.
 */
export function fornecedoresForaIts(raiz: unknown): string[] {
  if (!objeto(raiz) || !objeto(raiz.providers_status)) return [];
  return Object.entries(raiz.providers_status)
    .filter(([, estado]) => texto(estado).trim().toLowerCase() !== "ok")
    .map(([nome]) => nome.slice(0, 40)).sort();
}

/** Uma resposta da ITS: o que veio vale, mesmo com `fornecedoresFora`. */
export type LeituraIts = { veiculos: Veiculo[]; fornecedoresFora: string[] };

/**
 * Onibus das `codigos` em respostas da API ITS, com as mesmas regras da janela
 * atual da SPPO. Devolve null quando nenhuma resposta tem o formato esperado.
 * Nao ha corte de "payload defasado": aqui o payload e de uma linha so, e um
 * unico onibus atrasado nao diz nada sobre a fonte.
 */
export function parseItsPayload(corpos: string[], codigos: string[], agoraMs: number): LeituraIts | null {
  const selecionados = new Set(codigos.map((codigo) => codigo.trim().toUpperCase()).filter(Boolean));
  const maisRecentes = new Map<string, RegistroSppo>();
  const fornecedoresFora = new Set<string>();
  let reconhecido = false;
  for (const corpo of corpos) {
    const raiz = parseJsonSeguro(corpo);
    if (!objeto(raiz) || !Array.isArray(raiz.data)) continue;
    reconhecido = true;
    for (const fornecedor of fornecedoresForaIts(raiz)) fornecedoresFora.add(fornecedor);
    for (const [ordemPayload, item] of raiz.data.entries()) {
      if (!objeto(item)) continue;
      const sentido = SENTIDO_ITS[texto(item.sentido).trim().toLowerCase()] ?? "";
      const registro = registroSppo({ ...item, sentido }, ordemPayload);
      if (!registro || !selecionados.has(registro.linhaCodigo.toUpperCase()) || registro.timestampGpsMs == null) continue;
      // Relogio adiantado nao pode esconder a posicao certa do mesmo onibus.
      if (registro.timestampGpsMs > agoraMs + 2 * 60_000) continue;
      const anterior = maisRecentes.get(registro.prefixo);
      if (!anterior || registroSppoMaisRecente(registro, anterior)) maisRecentes.set(registro.prefixo, registro);
    }
  }
  if (!reconhecido) return null;
  const linhasComSentido = new Set<string>();
  for (const registro of maisRecentes.values()) {
    if (registro.sentido) linhasComSentido.add(registro.linhaCodigo.toUpperCase());
  }
  const veiculos: Veiculo[] = [];
  for (const registro of maisRecentes.values()) {
    if (!coordenadaValida(registro.latitude, registro.longitude)) continue;
    if (!registro.sentido && linhasComSentido.has(registro.linhaCodigo.toUpperCase())) continue;
    const idade = agoraMs - registro.timestampMs;
    if (idade > MAX_IDADE_GPS_SPPO_ATRASADO_MS) continue;
    const veiculo = veiculoSppo(registro);
    veiculos.push(idade > LIMIAR_ATRASO_SPPO_MS ? { ...veiculo, atrasado: true } : veiculo);
  }
  return { veiculos, fornecedoresFora: [...fornecedoresFora].sort() };
}

/** Servico publico -> `route_id` do GTFS que os onibus desse servico informaram. */
export type ServicosSppo = Record<string, string[]>;

export function parseBrtPayload(raw: string, codigos: string[] | null, agora = Date.now()): ResultadoFonte {
  const raiz = parseJsonSeguro(raw);
  if (!raiz) return { fonte: "BRT", veiculos: [], falhas: ["BRT: resposta invalida"] };
  const lista = Array.isArray(raiz) ? raiz : objeto(raiz) && Array.isArray(raiz.veiculos) ? raiz.veiculos : null;
  if (!lista) return { fonte: "BRT", veiculos: [], falhas: ["BRT: formato inesperado"] };
  const selecionados = codigos ? new Set(codigos.map((codigo) => codigo.toUpperCase())) : null;
  const candidatos: Array<Veiculo & { ordem: number }> = [];
  for (const [ordem, item] of lista.entries()) {
    if (!objeto(item)) continue;
    const linha = texto(item.linha).trim();
    const prefixo = texto(item.codigo).trim();
    const latitude = numeroFlex(item.latitude);
    const longitude = numeroFlex(item.longitude);
    if (!linha || linha === "0" || !prefixo || !coordenadaValida(latitude, longitude)) continue;
    if (selecionados && !selecionados.has(linha.toUpperCase())) continue;
    const dataHora = epochMs(item.dataHora) ?? 0;
    // O carro e real e a posicao vale; so o relogio nao serve. Vale o instante da leitura.
    const timestamp = dataHora > agora + FUTURO_TOLERAVEL_BRT_MS ? agora : dataHora;
    if (agora - timestamp > MAX_IDADE_GPS_BRT_MS) continue;
    // Ignicao desligada e parado: estacionado no terminal ou na garagem. Em
    // 24/09/2026, 93% dos BRT com sinal entre 10 e 60 min estavam assim.
    if (numeroFlex(item.ignicao) === 0 && (numeroFlex(item.velocidade) ?? 0) < 3) continue;
    candidatos.push({
      prefixo, latitude: latitude!, longitude: longitude!, velocidadeKmh: numeroFlex(item.velocidade),
      timestampMs: timestamp, linhaCodigo: linha, linhaNome: texto(item.trajeto) || null,
      sentido: texto(item.sentido) || null, direcaoGraus: rumoBrt(item.direcao), fonte: "BRT", ordem
    });
  }
  return { fonte: "BRT", veiculos: deduplicarBrtPorPrefixo(candidatos), falhas: [] };
}

/**
 * BRT pela ITS, com as regras de `parseBrtPayload` e os mesmos textos de sentido. A ITS
 * nao informa ignicao: entram ~47 carros parados (8%) que a `/gps/brt` deixaria de fora
 * (medido em 04/11/2026). Devolve null em formato desconhecido.
 */
export function parseBrtIts(raw: string, agora: number): LeituraIts | null {
  const raiz = parseJsonSeguro(raw);
  if (!objeto(raiz) || !Array.isArray(raiz.data)) return null;
  const candidatos: Veiculo[] = [];
  for (const item of raiz.data) {
    if (!objeto(item)) continue;
    const linha = texto(item.servico).trim();
    const prefixo = texto(item.id_veiculo).trim();
    const latitude = numeroFlex(item.latitude);
    const longitude = numeroFlex(item.longitude);
    if (!linha || linha === "0" || !prefixo || !coordenadaValida(latitude, longitude)) continue;
    const dataHora = timestampSppo(item.datetime) ?? 0;
    const timestamp = dataHora > agora + FUTURO_TOLERAVEL_BRT_MS ? agora : dataHora;
    if (agora - timestamp > MAX_IDADE_GPS_BRT_MS) continue;
    candidatos.push({
      prefixo, latitude: latitude!, longitude: longitude!, velocidadeKmh: numeroFlex(item.velocidade),
      timestampMs: timestamp, linhaCodigo: linha, linhaNome: null,
      sentido: texto(item.sentido) || null, direcaoGraus: rumoBrt(item.direcao), fonte: "BRT"
    });
  }
  return { veiculos: deduplicarBrtPorPrefixo(candidatos), fornecedoresFora: fornecedoresForaIts(raiz) };
}

/**
 * Em 12/10/2026 o BRT passou a mandar o rumo sem o ponto decimal quando ele e
 * menor que 100 graus: 76,6 chega como 766. Contra o deslocamento real entre
 * duas leituras, dividir por 10 o que passa de 360 deixa o erro mediano em 2
 * graus. De 0 a 360 o valor e ambiguo (293 pode ser 29,3) e segue como veio;
 * o app confere com o deslocamento.
 */
export function rumoBrt(valor: unknown): number | null {
  // Number("") e 0: o texto vazio que alguns veiculos mandam viraria "norte".
  const rumo = typeof valor === "string" && !valor.trim() ? null : numeroFlex(valor);
  if (rumo == null || rumo < 0 || rumo >= 1000) return null;
  return rumo > 360 ? rumo / 10 : rumo;
}

export function deduplicarBrtPorPrefixo<T extends Pick<Veiculo, "prefixo" | "timestampMs">>(veiculos: T[]): T[] {
  const unicos = new Map<string, T>();
  veiculos.forEach((veiculo) => {
    const anterior = unicos.get(veiculo.prefixo);
    if (!anterior || veiculo.timestampMs >= anterior.timestampMs) unicos.set(veiculo.prefixo, veiculo);
  });
  return [...unicos.values()];
}

type JsonRecord = Record<string, unknown>;
type RegistroSppo = {
  prefixo: string; linhaCodigo: string; latitude: number | null; longitude: number | null;
  velocidadeKmh: number | null; timestampMs: number; timestampGpsMs: number | null;
  timestampAuxiliarMs: number | null; ordemPayload: number; sentido: string | null; direcaoGraus: number | null;
};

function parseJsonSeguro(raw: string): unknown | null {
  const enquadrado = resultadoJson(raw);
  if (!enquadrado.encontrado || enquadrado.json == null) return null;
  try { return JSON.parse(enquadrado.json) as unknown; } catch { return null; }
}
function objeto(valor: unknown): valor is JsonRecord { return typeof valor === "object" && valor !== null && !Array.isArray(valor); }
function texto(valor: unknown): string { return typeof valor === "string" || typeof valor === "number" ? String(valor) : ""; }
function numeroFlex(valor: unknown): number | null {
  const numero = typeof valor === "number" ? valor : typeof valor === "string" ? Number(valor.trim().replace(",", ".")) : NaN;
  return Number.isFinite(numero) ? numero : null;
}
function epochMs(valor: unknown): number | null {
  if (typeof valor === "number") return valor >= 1e12 && valor <= 4.2e12 ? valor : null;
  if (typeof valor !== "string") return null;
  const textoValor = valor.trim();
  const numero = Number(textoValor);
  if (Number.isFinite(numero) && numero >= 1e12 && numero <= 4.2e12) return numero;
  const data = Date.parse(textoValor);
  return Number.isFinite(data) && data >= 1e12 && data <= 4.2e12 ? data : null;
}
export function coordenadaValida(latitude: number | null, longitude: number | null): boolean {
  return latitude != null && longitude != null && latitude >= -23.6 && latitude <= -22.0 && longitude >= -44.4 && longitude <= -42.5 && !(latitude === 0 && longitude === 0);
}
function maiorTimestampSppo(...valores: Array<number | null>): number | null {
  const validos = valores.filter((valor): valor is number => valor != null);
  return validos.length > 0 ? Math.max(...validos) : null;
}
function registroSppoMaisRecente(candidato: RegistroSppo, anterior: RegistroSppo): boolean {
  const principalCandidato = candidato.timestampGpsMs ?? candidato.timestampAuxiliarMs;
  const principalAnterior = anterior.timestampGpsMs ?? anterior.timestampAuxiliarMs;
  if (principalCandidato == null || principalAnterior == null) {
    if (principalCandidato == null && principalAnterior != null) return false;
    if (principalCandidato != null && principalAnterior == null) return true;
  } else if (principalCandidato !== principalAnterior) return principalCandidato > principalAnterior;
  if (candidato.timestampAuxiliarMs != null || anterior.timestampAuxiliarMs != null) {
    if (candidato.timestampAuxiliarMs == null) return false;
    if (anterior.timestampAuxiliarMs == null) return true;
    if (candidato.timestampAuxiliarMs !== anterior.timestampAuxiliarMs) return candidato.timestampAuxiliarMs > anterior.timestampAuxiliarMs;
  }
  return candidato.ordemPayload > anterior.ordemPayload;
}
function timestampSppo(valor: unknown): number | null {
  if (typeof valor === "number") return epochMs(valor);
  if (typeof valor !== "string") return null;
  const textoValor = valor.trim();
  if (!textoValor) return null;
  const numerico = Number(textoValor);
  if (Number.isFinite(numerico)) return epochMs(numerico);
  // Desde setembro de 2026 o "Z" da SPPO e UTC de verdade. Em agosto ele marcava
  // o relogio do Rio, e este parser somava 3 h; com a troca, a frota de 3 h antes
  // passou a aparecer como atual. A ITS usa o mesmo formato; se voltar a mudar, o
  // corte de idade por onibus derruba a frota em vez de mostra-la como atual.
  const timestamp = Date.parse(textoValor);
  return Number.isFinite(timestamp) ? timestamp : null;
}
