import { describe, expect, it, vi } from "vitest";
import {
  acumularTabela,
  aprenderRotasBrt,
  AVISO_PARCIAL_BRT,
  AVISO_RECURSO_BRT,
  BaseBrtIts,
  BaseNova,
  buscarGtfsRt,
  type RotasBrt,
  MontadorTabela,
  tabelaMudou,
  veiculoDaPosicao,
  type DependenciasBase,
  type DependenciasBrtIts,
  type MemoriaBaseNova,
  type RespostaGtfsRt,
  type TabelaRotas
} from "../src/base-nova";
import { decodificarGtfsRt, type PosicaoGtfsRt } from "../src/gtfs-rt";
import { fonteForaDoAr } from "../src/index";
import type { ResultadoFonte, Veiculo } from "../src/vehicle-parser";
import { arquivoGtfsRt, campoBytes, campoTexto, campoVarint, entidadeGtfsRt, type Entrada } from "./gtfs-rt-amostra";

const AGORA = Date.parse("2026-11-04T14:00:30Z");
const SEGUNDOS = Math.floor(AGORA / 1_000) - 20;
const arquivo = (...entradas: Entrada[]) => arquivoGtfsRt(SEGUNDOS, ...entradas);
const entidade = (entrada: Entrada) => entidadeGtfsRt(SEGUNDOS, entrada);

describe("decodificarGtfsRt", () => {
  it("le os campos usados e converte a velocidade para km/h", () => {
    const [posicao, ...resto] = decodificarGtfsRt(arquivo({ id: "B1", rota: "R361", direcao: 1, rumo: 90, ms: 10 }));
    expect(resto).toEqual([]);
    expect(posicao).toMatchObject({ prefixo: "B1", routeId: "R361", direcao: 1, rumo: 90, timestampMs: SEGUNDOS * 1_000 });
    expect(posicao.latitude).toBeCloseTo(-22.9, 4);
    expect(posicao.velocidadeKmh).toBeCloseTo(36, 3);
  });

  it("ignora campos desconhecidos e entidade sem veiculo", () => {
    const desconhecido = campoVarint(99, 7);
    const semVeiculo = campoBytes(2, campoTexto(1, "alerta"));
    const bytes = new Uint8Array([...desconhecido, ...semVeiculo, ...entidade({ id: "B2" })]);
    expect(decodificarGtfsRt(bytes).map((p) => p.prefixo)).toEqual(["B2"]);
  });

  it("descarta veiculo sem rota", () => {
    expect(decodificarGtfsRt(arquivo({ rota: "" }))).toEqual([]);
  });

  it("recusa arquivo truncado em vez de publicar meia frota", () => {
    const bytes = arquivo({ id: "B1" }, { id: "B2" });
    expect(() => decodificarGtfsRt(bytes.subarray(0, bytes.length - 3))).toThrow(/truncado/);
  });
});

describe("MontadorTabela", () => {
  it("junta paginas, ignora rotulos e marca quem anda", () => {
    const montador = new MontadorTabela();
    expect(montador.somar({ data: [
      { servico: "361", route_id: "R361", velocidade: 20 },
      { servico: "FORA DE OP", route_id: "R1", velocidade: 20 },
      { servico: "TREINO", route_id: "R2", velocidade: 20 },
      { servico: "2305 - A", route_id: "R3", velocidade: 20 }
    ] })).toBe(true);
    expect(montador.somar({ data: [
      { servico: "842", route_id: "R842", velocidade: 0 },
      { servico: "133", route_id: "", velocidade: 30 }
    ] })).toBe(true);
    expect(montador.concluir(AGORA)).toEqual({ rotas: { R361: "361", R842: "842" }, andando: ["361"], lidaEm: AGORA });
  });

  it("acusa pagina com formato desconhecido", () => {
    expect(new MontadorTabela().somar({ erro: "x" })).toBe(false);
    expect(new MontadorTabela().somar(null)).toBe(false);
  });

  it("so considera mudanca o que afeta a traducao", () => {
    const tabela = { rotas: { R1: "1" }, andando: ["1"], lidaEm: 1 };
    expect(tabelaMudou(null, tabela)).toBe(true);
    expect(tabelaMudou(tabela, { ...tabela, lidaEm: 2 })).toBe(false);
    expect(tabelaMudou(tabela, { ...tabela, rotas: { R1: "2" } })).toBe(true);
    expect(tabelaMudou(tabela, { ...tabela, andando: [] })).toBe(true);
  });
});

describe("acumularTabela", () => {
  const DIA = 24 * 60 * 60_000;
  const tabela = (rotas: Record<string, string>, campos: Partial<TabelaRotas> = {}): TabelaRotas => ({ rotas, andando: [], lidaEm: AGORA - 60 * 60_000, ...campos });

  it("mantem por 7 dias a rota que a leitura nova nao trouxe; quem anda e so da ultima", () => {
    const primeira = acumularTabela(null, tabela({ R1: "1", R2: "2" }, { andando: ["1", "2"] }), AGORA);
    const segunda = acumularTabela(primeira, tabela({ R1: "1" }, { andando: ["1"] }), AGORA + 6 * DIA);
    expect(segunda.rotas).toEqual({ R1: "1", R2: "2" });
    expect(segunda.andando).toEqual(["1"]);
    const terceira = acumularTabela(segunda, tabela({ R3: "3" }), AGORA + 8 * DIA);
    // R2 foi vista ha 8 dias; R1, ha 2.
    expect(terceira.rotas).toEqual({ R1: "1", R3: "3" });
  });

  it("a leitura nova vence quando a rota muda de linha", () => {
    expect(acumularTabela(tabela({ R1: "LECD140" }), tabela({ R1: "685" }), AGORA).rotas).toEqual({ R1: "685" });
  });

  it("tabela gravada antes desta versao, sem as datas, vale pela hora em que foi lida", () => {
    expect(acumularTabela(tabela({ R1: "1" }, { lidaEm: AGORA - 2 * DIA }), tabela({ R2: "2" }), AGORA).rotas).toEqual({ R1: "1", R2: "2" });
    expect(acumularTabela(tabela({ R1: "1" }, { lidaEm: AGORA - 8 * DIA }), tabela({ R2: "2" }), AGORA).rotas).toEqual({ R2: "2" });
  });
});

describe("veiculoDaPosicao", () => {
  const posicao: PosicaoGtfsRt = {
    prefixo: "B1", routeId: "R", latitude: -22.9, longitude: -43.2, velocidadeKmh: 36, rumo: 90,
    timestampMs: AGORA - 20_000, direcao: 1
  };

  it("traduz o sentido e usa a fonte que o app conhece", () => {
    expect(veiculoDaPosicao(posicao, "361", false, AGORA)).toMatchObject({ sentido: "V", fonte: "SPPO", linhaCodigo: "361" });
    expect(veiculoDaPosicao({ ...posicao, direcao: 0 }, "361", false, AGORA)?.sentido).toBe("I");
    expect(veiculoDaPosicao({ ...posicao, direcao: 0 }, "361", true, AGORA)?.sentido).toBe("C");
  });

  it("recusa coordenada fora do estado, relogio adiantado e posicao velha", () => {
    expect(veiculoDaPosicao({ ...posicao, latitude: 10 }, "361", false, AGORA)).toBeNull();
    expect(veiculoDaPosicao({ ...posicao, timestampMs: AGORA + 5 * 60_000 }, "361", false, AGORA)).toBeNull();
    expect(veiculoDaPosicao({ ...posicao, timestampMs: AGORA - 40 * 60_000 }, "361", false, AGORA)).toBeNull();
  });

  it("marca atrasado acima de 2 min", () => {
    expect(veiculoDaPosicao({ ...posicao, timestampMs: AGORA - 3 * 60_000 }, "361", false, AGORA)?.atrasado).toBe(true);
  });
});

function veiculoIts(prefixo: string, linha: string, campos: Partial<Veiculo> = {}): Veiculo {
  return {
    prefixo, latitude: -22.8, longitude: -43.1, velocidadeKmh: 10, timestampMs: AGORA - 5_000,
    linhaCodigo: linha, sentido: "V", direcaoGraus: null, fonte: "SPPO", ...campos
  };
}

function montar(campos: Partial<DependenciasBase> & { tabela?: () => Promise<TabelaRotas | null> } = {}) {
  const relogio = { agora: AGORA };
  const eventos: Array<Record<string, unknown>> = [];
  const buscarGtfsRt = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1", rota: "R361" }), etag: "e1" }));
  const priorizar = vi.fn();
  const base = new BaseNova({
    agora: () => relogio.agora,
    buscarGtfsRt,
    esperar: () => new Promise(() => undefined),
    tabela: async () => ({ rotas: { R361: "361", R842: "842", R133: "133" }, andando: ["361", "842"], lidaEm: AGORA }),
    consultarIts: async () => null,
    priorizar,
    registrar: (evento) => eventos.push(evento),
    ...campos
  });
  return { base, relogio, eventos, buscarGtfsRt, priorizar };
}

describe("BaseNova", () => {
  it("traduz o route_id e devolve so as linhas pedidas", async () => {
    const { base } = montar({
      buscarGtfsRt: async () => ({ status: 200, bytes: arquivo({ id: "B1", rota: "R361" }, { id: "B2", rota: "R133" }, { id: "B3", rota: "SEMTABELA" }), etag: null })
    });
    const resultado = await base.consultar(["361"]);
    expect(resultado.falhas).toEqual([]);
    expect(resultado.veiculos.map((v) => [v.prefixo, v.linhaCodigo, v.fonte])).toEqual([["B1", "361", "SPPO"]]);
    expect(resultado.estado).toBeUndefined();
  });

  it("le a origem no maximo a cada 30 s e revalida com o ETag", async () => {
    const { base, relogio, buscarGtfsRt } = montar();
    await base.consultar(["361"]);
    relogio.agora += 15_000;
    await base.consultar(["361"]);
    expect(buscarGtfsRt).toHaveBeenCalledTimes(1);
    buscarGtfsRt.mockResolvedValueOnce({ status: 304 });
    relogio.agora += 16_000;
    const resultado = await base.consultar(["361"]);
    expect(buscarGtfsRt).toHaveBeenCalledTimes(2);
    expect(buscarGtfsRt).toHaveBeenLastCalledWith("e1");
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
    expect(resultado.observadoEm).toBe(relogio.agora);
  });

  describe("frescor do GTFS-RT", () => {
    const com = (modificadoEm: number): RespostaGtfsRt => ({ status: 200, bytes: arquivo({ id: "B1", rota: "R361" }), etag: "e1", modificadoEm });

    it("segue o relogio da origem: Last-Modified + 31 s, e nao 30 s da nossa leitura", async () => {
      const buscar = vi.fn(async () => com(AGORA - 25_000));
      const { base, relogio } = montar({ buscarGtfsRt: buscar });
      await base.consultar(["361"]);
      relogio.agora = AGORA + 5_999;
      await base.consultar(["361"]);
      expect(buscar).toHaveBeenCalledTimes(1);
      relogio.agora = AGORA + 6_000;
      await base.consultar(["361"]);
      expect(buscar).toHaveBeenCalledTimes(2);
    });

    it("arquivo atrasado na origem: no maximo uma tentativa a cada 5 s", async () => {
      const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => com(AGORA - 40_000));
      const { base, relogio } = montar({ buscarGtfsRt: buscar });
      await base.consultar(["361"]);
      buscar.mockResolvedValue({ status: 304, modificadoEm: null });
      for (const [ms, chamadas] of [[4_000, 1], [5_000, 2], [9_000, 2], [10_000, 3]]) {
        relogio.agora = AGORA + ms;
        await base.consultar(["361"]);
        expect(buscar).toHaveBeenCalledTimes(chamadas);
      }
    });

    it("relogio da origem adiantado nao segura a proxima leitura alem de 31 s", async () => {
      const buscar = vi.fn(async () => com(AGORA + 60 * 60_000));
      const { base, relogio } = montar({ buscarGtfsRt: buscar });
      await base.consultar(["361"]);
      relogio.agora = AGORA + 31_000;
      await base.consultar(["361"]);
      expect(buscar).toHaveBeenCalledTimes(2);
    });

    it("depois de uma falha sem foto, espera 5 s para tentar de novo", async () => {
      const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => { throw new Error("fora"); });
      const { base, relogio } = montar({ buscarGtfsRt: buscar });
      await base.consultar(["361"]);
      relogio.agora += 4_000;
      await base.consultar(["361"]);
      expect(buscar).toHaveBeenCalledTimes(1);
      relogio.agora += 1_000;
      await base.consultar(["361"]);
      expect(buscar).toHaveBeenCalledTimes(2);
    });

    it("le o Last-Modified da resposta, inclusive no 304", async () => {
      const cabecalhos = { "Last-Modified": "Wed, 04 Nov 2026 14:00:05 GMT", ETag: "e" };
      const fetchFalso = vi.fn<typeof fetch>(async () => new Response(new Uint8Array([1]), { headers: cabecalhos }));
      vi.stubGlobal("fetch", fetchFalso);
      try {
        const modificadoEm = Date.parse("2026-11-04T14:00:05Z");
        expect(await buscarGtfsRt(null)).toMatchObject({ status: 200, etag: "e", modificadoEm });
        fetchFalso.mockResolvedValue(new Response(null, { status: 304, headers: cabecalhos }));
        expect(await buscarGtfsRt("e")).toEqual({ status: 304, modificadoEm });
        fetchFalso.mockResolvedValue(new Response(null, { status: 304 }));
        expect(await buscarGtfsRt("e")).toEqual({ status: 304, modificadoEm: null });
      } finally {
        vi.unstubAllGlobals();
      }
    });
  });

  it("objeto frio com o GTFS-RT travado: em 5 s responde com o que a ITS ja trouxe", async () => {
    const esperas: number[] = [];
    const its = vi.fn(async () => [veiculoIts("I1", "361")]);
    its.mockResolvedValueOnce([]);
    const { base } = montar({
      buscarGtfsRt: () => new Promise(() => undefined), consultarIts: its,
      esperar: async (ms) => { esperas.push(ms); }
    });
    const resultado = await base.consultar(["361"]);
    expect(esperas).toEqual([5_000]);
    // A primeira consulta a ITS voltou vazia; enquanto o GTFS-RT demorava, o onibus chegou.
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["I1"]);
    expect(resultado.estado).toBe("stale");
  });

  it("conta para o diagnostico os onibus sem traducao depois de combinar com a ITS", async () => {
    let its: Veiculo[] = [];
    const { base } = montar({
      buscarGtfsRt: async () => ({ status: 200, bytes: arquivo({ id: "B1", rota: "R361" }, { id: "B2", rota: "NOVA" }, { id: "B3", rota: "NOVA" }), etag: null }),
      consultarIts: async () => its
    });
    expect(base.estado()).toBeNull();
    await base.consultar(["361"]);
    expect(base.estado()).toMatchObject({ onibus: 3, semTraducao: 2, rotasSemTraducao: ["NOVA"] });
    its = [veiculoIts("B2", "842")];
    await base.consultar(["842"]);
    expect(base.estado()).toMatchObject({ semTraducao: 1 });
  });

  it("a posicao mais nova da ITS vence a do GTFS-RT", async () => {
    const { base, eventos } = montar({ consultarIts: async () => [veiculoIts("B1", "361")] });
    const { veiculos } = await base.consultar(["361"]);
    expect(veiculos.map((v) => [v.prefixo, v.latitude, v.sentido])).toEqual([["B1", -22.8, "V"]]);
    expect(eventos.find((e) => e.evento === "its_resultado")).toMatchObject({ maisNovos: 1, novos: 0 });
  });

  it("a linha informada pela ITS vence a da tabela", async () => {
    let its: Veiculo[] = [veiculoIts("B1", "842", { timestampMs: AGORA - 60_000 })];
    const { base } = montar({ consultarIts: async () => its });
    await base.consultar(["842", "361"]);
    its = [];
    // A foto diz 361; a ITS, ha pouco, disse 842.
    const { veiculos } = await base.consultar(["361"]);
    expect(veiculos).toEqual([]);
    expect((await base.consultar(["842"])).veiculos.map((v) => [v.prefixo, v.linhaCodigo])).toEqual([["B1", "842"]]);
  });

  it("linha circular aprendida na ITS sai como C do GTFS-RT", async () => {
    let its: Veiculo[] = [veiculoIts("X", "361", { sentido: "C" })];
    const { base } = montar({ consultarIts: async () => its });
    await base.consultar(["361"]);
    its = [];
    const { veiculos } = await base.consultar(["361"]);
    expect(veiculos.find((v) => v.prefixo === "B1")?.sentido).toBe("C");
  });

  it("onibus que sumiu fica na memoria por 4 min e depois sai", async () => {
    const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1" }, { id: "B2", ts: SEGUNDOS }), etag: null }));
    const { base, relogio } = montar({ buscarGtfsRt: buscar });
    expect((await base.consultar(["361"])).veiculos).toHaveLength(2);
    buscar.mockResolvedValue({ status: 200, bytes: arquivo({ id: "B1", ts: SEGUNDOS + 200 }), etag: null });
    relogio.agora += 3 * 60_000;
    expect((await base.consultar(["361"])).veiculos.map((v) => v.prefixo).sort()).toEqual(["B1", "B2"]);
    buscar.mockResolvedValue({ status: 200, bytes: arquivo({ id: "B1", ts: SEGUNDOS + 400 }), etag: null });
    relogio.agora += 2 * 60_000;
    expect((await base.consultar(["361"])).veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
  });

  describe("memoria gravada no objeto", () => {
    function armazenamento() {
      const guardado: { memoria?: MemoriaBaseNova } = {};
      const gravarMemoria = vi.fn(async (memoria: MemoriaBaseNova) => { guardado.memoria = structuredClone(memoria); });
      const lerMemoria = vi.fn(async () => structuredClone(guardado.memoria));
      return { guardado, gravarMemoria, lerMemoria };
    }

    it("depois de reiniciar, nao troca a posicao da ITS pela do GTFS-RT, mais velha", async () => {
      const disco = armazenamento();
      const daIts = veiculoIts("B1", "361", { timestampMs: AGORA - 5_000 });
      const antes = montar({ consultarIts: async () => [daIts], lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      expect((await antes.base.consultar(["361"])).veiculos[0].timestampMs).toBe(AGORA - 5_000);
      expect(disco.gravarMemoria).toHaveBeenCalledTimes(1);

      // Objeto novo (deploy ou despejo): a ITS ainda nao colheu, o GTFS-RT tem a posicao de 20 s atras.
      const depois = montar({ lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      depois.relogio.agora = AGORA + 10_000;
      const { veiculos } = await depois.base.consultar(["361"]);
      expect(veiculos.map((v) => [v.prefixo, v.timestampMs, v.latitude])).toEqual([["B1", AGORA - 5_000, -22.8]]);
    });

    it("guarda a linha da ITS: o onibus nao volta para a linha da tabela", async () => {
      const disco = armazenamento();
      const antes = montar({ consultarIts: async () => [veiculoIts("B1", "842")], lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      await antes.base.consultar(["842", "361"]);
      const depois = montar({ lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      depois.relogio.agora = AGORA + 10_000;
      expect((await depois.base.consultar(["361"])).veiculos).toEqual([]);
      expect((await depois.base.consultar(["842"])).veiculos.map((v) => [v.prefixo, v.linhaCodigo])).toEqual([["B1", "842"]]);
    });

    it("grava no maximo a cada 30 s e le uma vez so", async () => {
      const disco = armazenamento();
      const { base, relogio } = montar({ lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      await base.consultar(["361"]);
      relogio.agora += 15_000;
      await base.consultar(["361"]);
      expect(disco.gravarMemoria).toHaveBeenCalledTimes(1);
      relogio.agora += 16_000;
      await base.consultar(["361"]);
      expect(disco.gravarMemoria).toHaveBeenCalledTimes(2);
      expect(disco.lerMemoria).toHaveBeenCalledTimes(1);
    });

    it("ignora memoria mais velha que 4 min e segue quando o disco falha", async () => {
      const disco = armazenamento();
      const antes = montar({ consultarIts: async () => [veiculoIts("B9", "361")], lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      await antes.base.consultar(["361"]);
      const depois = montar({ lerMemoria: disco.lerMemoria, gravarMemoria: disco.gravarMemoria });
      depois.relogio.agora = AGORA + 5 * 60_000;
      expect((await depois.base.consultar(["361"])).veiculos.map((v) => v.prefixo)).not.toContain("B9");

      const quebrado = montar({
        lerMemoria: async () => { throw new Error("disco"); },
        gravarMemoria: async () => { throw new Error("disco"); }
      });
      const resultado = await quebrado.base.consultar(["361"]);
      expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
      expect(quebrado.eventos.filter((e) => e.evento === "base_nova_memoria_falhou").map((e) => e.acao)).toEqual(["ler", "gravar"]);
    });
  });

  it("nao volta para tras quando a origem traz posicao mais velha", async () => {
    const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1", ts: SEGUNDOS, lat: -22.7 }), etag: null }));
    const { base, relogio } = montar({ buscarGtfsRt: buscar });
    await base.consultar(["361"]);
    buscar.mockResolvedValue({ status: 200, bytes: arquivo({ id: "B1", ts: SEGUNDOS - 60, lat: -22.6 }), etag: null });
    relogio.agora += 31_000;
    const { veiculos } = await base.consultar(["361"]);
    expect(veiculos[0].timestampMs).toBe(SEGUNDOS * 1_000);
  });

  it("com a origem fora, segue na foto por ate 10 min, avisando depois do primeiro minuto", async () => {
    const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1" }), etag: null }));
    const { base, relogio, eventos } = montar({ buscarGtfsRt: buscar });
    await base.consultar(["361"]);
    buscar.mockRejectedValue(new Error("GTFS-RT HTTP 500"));
    relogio.agora += 90_000;
    const resultado = await base.consultar(["361"]);
    expect(resultado.estado).toBe("stale");
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
    expect(eventos.some((e) => e.evento === "gtfs_rt_falhou")).toBe(true);
    relogio.agora += 15 * 60_000;
    const depois = await base.consultar(["361"]);
    expect(depois.estado).toBe("error");
    expect(depois.falhas[0]).toMatch(/indisponiveis/);
  });

  it("arquivo parado na origem nao finge frota viva, mesmo com 304", async () => {
    const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1" }), etag: "e" }));
    const { base, relogio } = montar({ buscarGtfsRt: buscar });
    await base.consultar(["361"]);
    buscar.mockResolvedValue({ status: 304 });
    relogio.agora += 6 * 60_000;
    expect((await base.consultar(["361"])).estado).toBe("error");
  });

  it("recusa arquivo vazio e mantem a foto anterior", async () => {
    const buscar = vi.fn(async (): Promise<RespostaGtfsRt> => ({ status: 200, bytes: arquivo({ id: "B1" }), etag: null }));
    const { base, relogio } = montar({ buscarGtfsRt: buscar });
    await base.consultar(["361"]);
    buscar.mockResolvedValue({ status: 200, bytes: arquivo(), etag: null });
    relogio.agora += 31_000;
    expect((await base.consultar(["361"])).veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
  });

  it("sem GTFS-RT, responde so com a ITS e avisa", async () => {
    const { base } = montar({
      buscarGtfsRt: async () => { throw new Error("fora"); },
      consultarIts: async () => [veiculoIts("I1", "361")]
    });
    const resultado = await base.consultar(["361"]);
    expect(resultado.falhas).toEqual([]);
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["I1"]);
    expect(resultado.avisos?.[0]).toMatch(/so com a ITS/);
    expect(resultado.estado).toBe("stale");
  });

  it("sem tabela, responde so com a ITS", async () => {
    const { base } = montar({ tabela: async () => null, consultarIts: async () => [veiculoIts("I1", "361")] });
    const resultado = await base.consultar(["361"]);
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["I1"]);
    expect(resultado.avisos?.[0]).toMatch(/tabela/);
  });

  it("falha da ITS nao derruba a base", async () => {
    const { base } = montar({ consultarIts: async () => { throw new Error("cota"); } });
    const resultado = await base.consultar(["361"]);
    expect(resultado.falhas).toEqual([]);
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["B1"]);
  });

  it("prioriza so linha pedida, sem onibus na foto e com onibus andando", async () => {
    const { base, priorizar } = montar();
    await base.consultar(["361", "842", "133", "FORA"]);
    // 361 esta na foto; 133 nao anda; FORA nao esta na tabela.
    expect(priorizar).toHaveBeenLastCalledWith(["361", "842", "133", "FORA"], ["842"]);
  });
});

describe("fonteForaDoAr", () => {
  const base: ResultadoFonte = { fonte: "SPPO", veiculos: [], falhas: [] };

  it("linha sem onibus nao e queda da origem", () => {
    expect(fonteForaDoAr(base, AGORA)).toBe(false);
  });

  it("frota vazia e erro da origem contam como queda", () => {
    expect(fonteForaDoAr({ ...base, frotaVazia: true }, AGORA)).toBe(true);
    expect(fonteForaDoAr({ ...base, falhas: ["SPPO: upstream HTTP 404"] }, AGORA)).toBe(true);
    expect(fonteForaDoAr({ ...base, falhas: ["SPPO: dados defasados em 9 min"] }, AGORA)).toBe(true);
  });

  it("limite nosso nao troca a fonte", () => {
    expect(fonteForaDoAr({ ...base, falhas: ["SPPO: limite upstream atingido"] }, AGORA)).toBe(false);
  });

  it("foto antiga so conta depois de 2 min", () => {
    expect(fonteForaDoAr({ ...base, estado: "stale", observadoEm: AGORA - 60_000 }, AGORA)).toBe(false);
    expect(fonteForaDoAr({ ...base, estado: "stale", observadoEm: AGORA - 121_000 }, AGORA)).toBe(true);
  });
});

/** Como o `ColetorIts`: a base recebe a resposta ja interpretada. */
const interpretado = (ler: (agora: number) => Promise<string | null>): DependenciasBrtIts["ler"] => async (agora, interpretar) => {
  const texto = await ler(agora);
  return texto == null ? null : interpretar(texto);
};

describe("BaseBrtIts", () => {
  const item = (campos: Record<string, unknown> = {}) => ({
    id_veiculo: "C1", servico: "50", sentido: "ida", latitude: -22.9, longitude: -43.3, velocidade: 40,
    direcao: 766, datetime: "2026-11-04T14:00:10Z", ...campos
  });
  const corpo = (...itens: unknown[]) => JSON.stringify({ data: itens, next_cursor: null });

  function montarBrt(ler: (agora: number) => Promise<string | null>) {
    const relogio = { agora: AGORA };
    const eventos: Array<Record<string, unknown>> = [];
    const espia = vi.fn(ler);
    const base = new BaseBrtIts({
      agora: () => relogio.agora, ler: interpretado(espia), esperar: () => new Promise(() => undefined), registrar: (e) => eventos.push(e)
    });
    return { base, relogio, espia, eventos };
  }

  it("aplica as regras do BRT e mantem o sentido por extenso", async () => {
    const { base } = montarBrt(async () => corpo(
      item(),
      item({ id_veiculo: "ZERO", servico: "0" }),
      item({ id_veiculo: "VELHO", datetime: "2026-11-04T13:30:00Z" }),
      item({ id_veiculo: "FORA", latitude: 10 })
    ));
    const { veiculos, falhas } = await base.consultar(null);
    expect(falhas).toEqual([]);
    expect(veiculos.map((v) => [v.prefixo, v.linhaCodigo, v.sentido, v.fonte, v.direcaoGraus])).toEqual([["C1", "50", "ida", "BRT", 76.6]]);
  });

  it("fica com a posicao mais nova do carro e filtra as linhas", async () => {
    const { base } = montarBrt(async () => corpo(
      item({ datetime: "2026-11-04T14:00:01Z", latitude: -22.8 }),
      item({ datetime: "2026-11-04T14:00:20Z", latitude: -22.7 }),
      item({ id_veiculo: "C2", servico: "60" })
    ));
    expect((await base.consultar(["50"])).veiculos.map((v) => [v.prefixo, v.latitude])).toEqual([["C1", -22.7]]);
  });

  it("minuto parcial mantem da foto anterior quem ele nao trouxe, ate 2 min", async () => {
    const respostas = [
      corpo(item(), item({ id_veiculo: "C2", datetime: "2026-11-04T14:00:05Z" })),
      // 30 s depois: o minuto novo so trouxe o C1, mais adiante.
      corpo(item({ datetime: "2026-11-04T14:00:38Z", latitude: -22.8 })),
      corpo(item({ datetime: "2026-11-04T14:02:30Z", latitude: -22.7 }))
    ];
    const { base, relogio } = montarBrt(async () => respostas.shift() ?? null);
    await base.consultar(null);
    relogio.agora += 30_000;
    const posicoes = (await base.consultar(null)).veiculos.map((v) => [v.prefixo, v.latitude]).sort();
    expect(posicoes).toEqual([["C1", -22.8], ["C2", -22.9]]);
    // Mais de 2 min depois da ultima posicao, o C2 sai.
    relogio.agora += 120_000;
    expect((await base.consultar(null)).veiculos.map((v) => v.prefixo)).toEqual(["C1"]);
  });

  it("posicao mais velha no minuto novo nao substitui a da foto anterior", async () => {
    const respostas = [
      corpo(item({ datetime: "2026-11-04T14:00:30Z", latitude: -22.8 })),
      corpo(item({ datetime: "2026-11-04T14:00:10Z", latitude: -22.9 }))
    ];
    const { base, relogio } = montarBrt(async () => respostas.shift() ?? null);
    await base.consultar(null);
    relogio.agora += 21_000;
    expect((await base.consultar(null)).veiculos.map((v) => v.latitude)).toEqual([-22.8]);
  });

  it("le no maximo a cada 20 s", async () => {
    const { base, relogio, espia } = montarBrt(async () => corpo(item()));
    await base.consultar(null);
    relogio.agora += 10_000;
    await base.consultar(null);
    expect(espia).toHaveBeenCalledTimes(1);
    relogio.agora += 11_000;
    await base.consultar(null);
    expect(espia).toHaveBeenCalledTimes(2);
  });

  it("com a ITS fora, segue na foto por 10 min e depois falha", async () => {
    const respostas: Array<string | null> = [corpo(item()), null, null];
    const { base, relogio } = montarBrt(async () => respostas.shift() ?? null);
    await base.consultar(null);
    relogio.agora += 60_000;
    const velha = await base.consultar(null);
    expect(velha.estado).toBe("stale");
    expect(velha.veiculos).toHaveLength(1);
    relogio.agora += 10 * 60_000;
    const depois = await base.consultar(null);
    expect(depois.falhas).toEqual(["BRT: ITS indisponivel"]);
  });

  it("recusa formato novo e resposta vazia sem apagar a foto", async () => {
    const respostas = [corpo(item()), "<html>", corpo()];
    const { base, relogio, eventos } = montarBrt(async () => respostas.shift() ?? null);
    await base.consultar(null);
    for (let i = 0; i < 2; i++) {
      relogio.agora += 21_000;
      expect((await base.consultar(null)).veiculos).toHaveLength(1);
    }
    expect(eventos.filter((e) => e.evento === "brt_its_invalido")).toHaveLength(2);
  });
});

describe("BaseBrtIts com o GTFS-RT do BRT como recurso", () => {
  const item = (campos: Record<string, unknown> = {}) => ({
    id_veiculo: "C1", servico: "51", sentido: "ida", latitude: -22.9, longitude: -43.3, velocidade: 40,
    direcao: 90, datetime: "2026-11-04T14:00:10Z", ...campos
  });
  const corpo = (...itens: unknown[]) => JSON.stringify({ data: itens, next_cursor: null });
  const rt = (...entradas: Entrada[]): RespostaGtfsRt => ({ status: 200, bytes: arquivo(...entradas), etag: null });

  function montar(its: () => string | null, gtfsRt: () => RespostaGtfsRt, guardadas?: RotasBrt) {
    const relogio = { agora: AGORA };
    const eventos: Array<Record<string, unknown>> = [];
    const gravadas: RotasBrt[] = [];
    const buscarRt = vi.fn(async () => gtfsRt());
    const base = new BaseBrtIts({
      agora: () => relogio.agora,
      ler: interpretado(async () => its()),
      esperar: () => new Promise(() => undefined),
      registrar: (e) => eventos.push(e),
      buscarGtfsRtBrt: buscarRt,
      lerRotas: async () => guardadas,
      gravarRotas: async (rotas) => { gravadas.push(rotas); }
    });
    return { base, relogio, eventos, gravadas, buscarRt };
  }

  it("aprende a linha pelo prefixo e fica com a mais votada", () => {
    const frota = [
      { prefixo: "A", linhaCodigo: "51" }, { prefixo: "B", linhaCodigo: "51" }, { prefixo: "C", linhaCodigo: "esp01" }
    ] as Veiculo[];
    const posicoes = [
      { prefixo: "A", routeId: "20000511110" }, { prefixo: "B", routeId: "20000511110" },
      { prefixo: "C", routeId: "20000EXEC1110" }, { prefixo: "D", routeId: "20000601110" }
    ] as PosicaoGtfsRt[];
    expect(aprenderRotasBrt(posicoes, frota, AGORA)).toEqual({
      "20000511110": { linha: "51", em: AGORA }, "20000EXEC1110": { linha: "ESP01", em: AGORA }
    });
  });

  it("com a ITS no ar, responde pela ITS e grava a tabela aprendida", async () => {
    const { base, gravadas } = montar(() => corpo(item()), () => rt({ id: "C1", rota: "R51" }));
    const resultado = await base.consultar(null);
    expect(resultado.avisos).toEqual([]);
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["C1"]);
    expect(gravadas).toEqual([{ v: 1, rotas: { R51: { linha: "51", em: AGORA } } }]);
  });

  it("revisa a tabela no maximo a cada 10 min", async () => {
    const { base, relogio, buscarRt } = montar(() => corpo(item()), () => rt({ id: "C1", rota: "R51" }));
    await base.consultar(null);
    relogio.agora += 5 * 60_000;
    await base.consultar(null);
    expect(buscarRt).toHaveBeenCalledTimes(1);
  });

  it("com a ITS fora ha mais de 2 min, entra o GTFS-RT com a linha e o sentido", async () => {
    const respostas: Array<string | null> = [corpo(item())];
    const { base, relogio, eventos } = montar(() => respostas.shift() ?? null, () => rt(
      { id: "C1", rota: "R51", direcao: 1, lat: -22.95, ts: SEGUNDOS + 150 },
      { id: "SEMROTA", rota: "R99" }
    ));
    await base.consultar(null);
    relogio.agora += 3 * 60_000;
    const resultado = await base.consultar(["51"]);
    expect(resultado.avisos).toEqual([AVISO_RECURSO_BRT]);
    expect(resultado.estado).toBe("stale");
    expect(resultado.veiculos.map((v) => [v.prefixo, v.linhaCodigo, v.sentido, v.fonte])).toEqual([["C1", "51", "volta", "BRT"]]);
    expect(resultado.veiculos[0].latitude).toBeCloseTo(-22.95, 4);
    expect(eventos.some((e) => e.evento === "brt_recurso_gtfs_rt")).toBe(true);
  });

  it("mantem da foto velha da ITS quem o GTFS-RT nao publica", async () => {
    const respostas: Array<string | null> = [corpo(item(), item({ id_veiculo: "PARADO" }))];
    const { base, relogio } = montar(() => respostas.shift() ?? null, () => rt({ id: "C1", rota: "R51", ts: SEGUNDOS + 150 }));
    await base.consultar(null);
    relogio.agora += 3 * 60_000;
    expect((await base.consultar(null)).veiculos.map((v) => v.prefixo).sort()).toEqual(["C1", "PARADO"]);
  });

  it("depois de reiniciar, usa a tabela do disco mesmo sem a ITS", async () => {
    const guardadas: RotasBrt = { v: 1, rotas: { R51: { linha: "51", em: AGORA - 60_000 } } };
    const { base } = montar(() => null, () => rt({ id: "C9", rota: "R51" }), guardadas);
    const resultado = await base.consultar(null);
    expect(resultado.falhas).toEqual([]);
    expect(resultado.veiculos.map((v) => [v.prefixo, v.linhaCodigo])).toEqual([["C9", "51"]]);
  });

  it("ITS fora: no maximo uma tentativa a cada 5 s", async () => {
    const ler = vi.fn(() => null);
    const { base, relogio } = montar(ler, () => rt({ id: "C1" }));
    await base.consultar(null);
    relogio.agora += 4_000;
    await base.consultar(null);
    expect(ler).toHaveBeenCalledTimes(1);
    relogio.agora += 1_000;
    await base.consultar(null);
    expect(ler).toHaveBeenCalledTimes(2);
  });

  it("objeto frio com a ITS travada: depois de 5 s cai para o GTFS-RT, ja lido em paralelo", async () => {
    const esperas: number[] = [];
    const buscarRt = vi.fn(async () => rt({ id: "C9", rota: "R51" }));
    const base = new BaseBrtIts({
      agora: () => AGORA,
      ler: () => new Promise(() => undefined),
      esperar: async (ms) => { esperas.push(ms); await new Promise((seguir) => setTimeout(seguir, 5)); },
      registrar: () => undefined,
      buscarGtfsRtBrt: buscarRt,
      lerRotas: async () => ({ v: 1, rotas: { R51: { linha: "51", em: AGORA } } })
    });
    const resultado = await base.consultar(null);
    expect(resultado.avisos).toEqual([AVISO_RECURSO_BRT]);
    expect(resultado.veiculos.map((v) => v.prefixo)).toEqual(["C9"]);
    expect(Math.max(...esperas)).toBe(5_000);
    expect(buscarRt).toHaveBeenCalledTimes(1);
  });

  it("fornecedor do BRT fora: usa o que veio e avisa; ha mais de 2 min, soma o GTFS-RT", async () => {
    let providers_status = { sonda: "ok" };
    let datetime = "2026-11-04T14:00:10Z";
    const { base, relogio, eventos } = montar(
      () => JSON.stringify({ data: [item({ datetime })], providers_status }),
      () => rt({ id: "C1", rota: "R51", ts: SEGUNDOS }, { id: "C2", rota: "R51", ts: SEGUNDOS + 100 })
    );
    expect((await base.consultar(null)).avisos).toEqual([]);
    providers_status = { sonda: "timeout" };
    relogio.agora += 60_000;
    const parcial = await base.consultar(null);
    expect(parcial.avisos).toEqual(["BRT: ITS parcial, sem sonda"]);
    expect(parcial.veiculos.map((v) => v.prefixo)).toEqual(["C1"]);
    expect(base.estado()).toMatchObject({ fornecedoresFora: ["sonda"], itsCompletaEm: AGORA, itsObtidaEm: AGORA + 60_000 });
    expect(eventos.some((e) => e.evento === "brt_its_parcial")).toBe(true);
    relogio.agora += 61_000;
    datetime = "2026-11-04T14:02:20Z";
    const somada = await base.consultar(null);
    expect(somada.avisos).toEqual([AVISO_PARCIAL_BRT]);
    expect(somada.veiculos.map((v) => [v.prefixo, v.timestampMs]).sort()).toEqual([
      ["C1", Date.parse(datetime)], ["C2", (SEGUNDOS + 100) * 1_000]
    ]);
  });

  it("gravacao das rotas que falha e refeita na revisao seguinte", async () => {
    const gravarRotas = vi.fn(async () => undefined).mockRejectedValueOnce(new Error("KV"));
    let agora = AGORA;
    const base = new BaseBrtIts({
      agora: () => agora, ler: interpretado(async () => corpo(item({ datetime: new Date(agora).toISOString() }))),
      esperar: () => new Promise(() => undefined),
      registrar: () => undefined, buscarGtfsRtBrt: async () => rt({ id: "C1", rota: "R51" }), gravarRotas
    });
    await base.consultar(null);
    agora += 10 * 60_000;
    await base.consultar(null);
    expect(gravarRotas).toHaveBeenCalledTimes(2);
  });

  it("sem tabela aprendida, falha como antes", async () => {
    const { base } = montar(() => null, () => rt({ id: "C9", rota: "R51" }));
    expect((await base.consultar(null)).falhas).toEqual(["BRT: ITS indisponivel"]);
  });

  it("descarta rota aprendida ha mais de 7 dias", async () => {
    const guardadas: RotasBrt = { v: 1, rotas: { R51: { linha: "51", em: AGORA - 8 * 24 * 60 * 60_000 } } };
    const { base } = montar(() => null, () => rt({ id: "C9", rota: "R51" }), guardadas);
    expect((await base.consultar(null)).falhas).toEqual(["BRT: ITS indisponivel"]);
  });

  it("GTFS-RT fora do ar tambem nao derruba a resposta da ITS", async () => {
    const { base, eventos } = montar(() => corpo(item()), () => { throw new Error("HTTP 503"); });
    expect((await base.consultar(null)).veiculos).toHaveLength(1);
    expect(eventos.some((e) => e.evento === "gtfs_rt_brt_falhou")).toBe(true);
  });
});
