import { afterEach, describe, expect, it, vi } from "vitest";
import { env as runtimeEnv } from "cloudflare:workers";
import { runInDurableObject } from "cloudflare:test";
import worker from "../src/index";
import {
  ConsultasFonte,
  INTERVALO_PERSISTENCIA_MS,
  SnapshotsFonte,
  type ArmazenamentoSnapshot,
  type ConsultaSnapshot
} from "../src/fonte-snapshot";
import { parseBrtPayload, type Veiculo } from "../src/vehicle-parser";
import type { UpstreamCoordinator } from "../src/upstream-coordinator";

/**
 * Em 21/10/2026 /veiculos estourou o limite de CPU do plano gratuito porque o
 * texto inteiro da origem passava pela requisicao. O snapshot agora vive no
 * Durable Object; estes testes garantem que as regras de frescor, prazo e
 * recuo continuam as de upstream.ts e que a saida e a mesma de antes.
 */
const AGORA = Date.parse("2026-10-21T20:20:00Z");

function consulta(campos: Partial<ConsultaSnapshot> = {}): ConsultaSnapshot {
  return {
    url: "https://dados.mobilidade.rio/gps/brt?a=1", limiteBytes: 20 * 1024 * 1024, chaveRateLimit: "veiculos:brt",
    chaveSnapshot: "brt/1", ttlMs: 15_000, ttlUltimoSucessoMs: 600_000, prazoRespostaMs: 0, ...campos
  };
}

const ok = (corpo: string) => ({ status: 200, corpo });

function discoEmMemoria() {
  const dados = new Map<string, unknown>();
  const armazenamento: ArmazenamentoSnapshot = {
    async get<T>(chaves: string[]) {
      return new Map(chaves.filter((chave) => dados.has(chave)).map((chave) => [chave, dados.get(chave) as T]));
    },
    async put(entradas) { for (const [chave, valor] of Object.entries(entradas)) dados.set(chave, valor); },
    async delete(chaves) { return chaves.filter((chave) => dados.delete(chave)).length; }
  };
  return { dados, armazenamento, put: vi.spyOn(armazenamento, "put") };
}

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("SnapshotsFonte: frescor", () => {
  it("reaproveita o texto da mesma chave dentro do TTL e busca de novo em chave nova ou TTL vencido", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const buscar = vi.fn().mockResolvedValueOnce(ok("[1]")).mockResolvedValueOnce(ok("[2]")).mockResolvedValueOnce(ok("[3]"));
    const fonte = new SnapshotsFonte(buscar);

    expect(await fonte.obter(consulta())).toEqual({ corpo: "[1]", estado: "fresh", observadoEm: AGORA });
    vi.setSystemTime(AGORA + 14_000);
    expect((await fonte.obter(consulta())).corpo).toBe("[1]");
    expect((await fonte.obter(consulta({ chaveSnapshot: "brt/2" }))).corpo).toBe("[2]");
    vi.setSystemTime(AGORA + 14_000 + 15_000);
    expect((await fonte.obter(consulta({ chaveSnapshot: "brt/2" }))).corpo).toBe("[3]");
    expect(buscar).toHaveBeenCalledTimes(3);
  });

  it("consultas simultaneas na mesma chave fazem uma unica busca", async () => {
    const buscar = vi.fn(async () => ok("[1]"));
    const fonte = new SnapshotsFonte(buscar);
    const resultados = await Promise.all([fonte.obter(consulta()), fonte.obter(consulta()), fonte.obter(consulta())]);
    expect(resultados.map((r) => r.corpo)).toEqual(["[1]", "[1]", "[1]"]);
    expect(buscar).toHaveBeenCalledTimes(1);
  });

  it("repassa url, limite e chave do limitador ao coordenador", async () => {
    const buscar = vi.fn(async () => ok("[]"));
    await new SnapshotsFonte(buscar).obter(consulta());
    expect(buscar).toHaveBeenCalledWith({
      url: "https://dados.mobilidade.rio/gps/brt?a=1", limiteBytes: 20 * 1024 * 1024, chaveRateLimit: "veiculos:brt"
    });
  });
});

describe("SnapshotsFonte: prazo e recuo", () => {
  it("passado o prazo responde com o ultimo sucesso e a busca termina no objeto", async () => {
    let liberar: (valor: { status: number; corpo: string }) => void = () => undefined;
    const buscar = vi.fn()
      .mockResolvedValueOnce(ok('["antigo"]'))
      .mockReturnValueOnce(new Promise((resolver) => { liberar = resolver; }));
    const fonte = new SnapshotsFonte(buscar);
    await fonte.obter(consulta());

    const inicio = Date.now();
    const rapido = await fonte.obter(consulta({ chaveSnapshot: "brt/2", prazoRespostaMs: 50 }));
    expect(Date.now() - inicio).toBeLessThan(1_000);
    expect(rapido).toMatchObject({ corpo: '["antigo"]', estado: "stale", falhaRecuperada: "upstream lento" });

    liberar(ok('["novo"]'));
    await vi.waitFor(async () => {
      expect(await fonte.obter(consulta({ chaveSnapshot: "brt/2" }))).toMatchObject({ corpo: '["novo"]', estado: "fresh" });
    });
    expect(buscar).toHaveBeenCalledTimes(2);
  });

  it("sem ultimo sucesso espera a busca mesmo passando do prazo", async () => {
    const buscar = vi.fn(() => new Promise<{ status: number; corpo: string }>((resolver) => setTimeout(() => resolver(ok('["frio"]')), 120)));
    const resultado = await new SnapshotsFonte(buscar).obter(consulta({ prazoRespostaMs: 20 }));
    expect(resultado).toMatchObject({ corpo: '["frio"]', estado: "fresh" });
  });

  it("falha da origem recua para o ultimo sucesso com a mesma marca de tempo", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const buscar = vi.fn().mockResolvedValueOnce(ok('["bom"]')).mockResolvedValueOnce({ status: 502, corpo: "timeout do upstream" });
    const fonte = new SnapshotsFonte(buscar);
    await fonte.obter(consulta());
    vi.setSystemTime(AGORA + 30_000);

    expect(await fonte.obter(consulta({ chaveSnapshot: "brt/2" }))).toEqual({
      corpo: '["bom"]', estado: "stale", observadoEm: AGORA, falhaRecuperada: "timeout do upstream"
    });
  });

  it("sem ultimo sucesso a falha sobe com a mensagem, e 429 vira limite atingido", async () => {
    await expect(new SnapshotsFonte(vi.fn(async () => ({ status: 502, corpo: "upstream HTTP 500" }))).obter(consulta()))
      .rejects.toThrow("upstream HTTP 500");
    await expect(new SnapshotsFonte(vi.fn(async () => ({ status: 429, corpo: "x" }))).obter(consulta()))
      .rejects.toThrow("limite upstream atingido");
  });

  it("ultimo sucesso vencido nao serve de recuo", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const buscar = vi.fn().mockResolvedValueOnce(ok("[1]")).mockResolvedValueOnce({ status: 502, corpo: "fora" });
    const fonte = new SnapshotsFonte(buscar);
    await fonte.obter(consulta());
    vi.setSystemTime(AGORA + 600_000);
    await expect(fonte.obter(consulta({ chaveSnapshot: "brt/2" }))).rejects.toThrow("fora");
  });

  it("texto 200 invalido nao vira snapshot e recua para o ultimo validado", async () => {
    const validar = (corpo: string) => { if (!corpo.startsWith("[")) throw new Error("payload invalido"); };
    const buscar = vi.fn().mockResolvedValueOnce(ok("[1]")).mockResolvedValueOnce(ok("Warning")).mockResolvedValueOnce(ok("[3]"));
    const fonte = new SnapshotsFonte(buscar);
    await fonte.obter(consulta(), validar);

    expect(await fonte.obter(consulta({ chaveSnapshot: "brt/2" }), validar)).toMatchObject({
      corpo: "[1]", estado: "stale", falhaRecuperada: expect.stringMatching(/resposta upstream invalida: payload invalido/)
    });
    // A chave 2 nao ficou com o texto invalido: a proxima consulta busca de novo.
    expect(await fonte.obter(consulta({ chaveSnapshot: "brt/2" }), validar)).toMatchObject({ corpo: "[3]", estado: "fresh" });
  });
});

describe("SnapshotsFonte: copia em disco", () => {
  it("objeto reiniciado recua para o ultimo sucesso gravado, inclusive texto em varias partes", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const disco = discoEmMemoria();
    const grande = `[${'"x",'.repeat(600_000)}"fim"]`;
    await new SnapshotsFonte(vi.fn(async () => ok(grande)), disco.armazenamento).obter(consulta());
    await vi.waitFor(() => expect(disco.put).toHaveBeenCalledTimes(1));
    expect([...disco.dados.keys()].filter((chave) => !chave.endsWith("meta")).length).toBeGreaterThan(1);

    vi.setSystemTime(AGORA + 60_000);
    const reiniciado = new SnapshotsFonte(vi.fn(async () => ({ status: 502, corpo: "fora" })), disco.armazenamento);
    const resultado = await reiniciado.obter(consulta({ chaveSnapshot: "brt/2" }));
    expect(resultado.corpo).toBe(grande);
    expect(resultado).toMatchObject({ estado: "stale", observadoEm: AGORA, falhaRecuperada: "fora" });
  });

  it("grava no maximo uma vez por intervalo", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const disco = discoEmMemoria();
    const fonte = new SnapshotsFonte(vi.fn(async () => ok("[1]")), disco.armazenamento);
    await fonte.obter(consulta({ chaveSnapshot: "a" }));
    vi.setSystemTime(AGORA + 60_000);
    await fonte.obter(consulta({ chaveSnapshot: "b" }));
    vi.setSystemTime(AGORA + INTERVALO_PERSISTENCIA_MS);
    await fonte.obter(consulta({ chaveSnapshot: "c" }));
    await vi.waitFor(() => expect(disco.put).toHaveBeenCalledTimes(2));
  });

  it("copia incompleta ou que nao passa na validacao e ignorada", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const disco = discoEmMemoria();
    disco.dados.set("ultimo-sucesso:v1:meta", { observadoEm: AGORA - 1_000, partes: 2, caracteres: 10 });
    disco.dados.set("ultimo-sucesso:v1:0", "[1]");
    const falha = vi.fn(async () => ({ status: 502, corpo: "fora" }));
    await expect(new SnapshotsFonte(falha, disco.armazenamento).obter(consulta())).rejects.toThrow("fora");

    disco.dados.set("ultimo-sucesso:v1:meta", { observadoEm: AGORA - 1_000, partes: 1, caracteres: 3 });
    const recusar = () => { throw new Error("formato antigo"); };
    await expect(new SnapshotsFonte(falha, disco.armazenamento).obter(consulta(), recusar)).rejects.toThrow("fora");
  });

  it("falha do disco nao derruba a resposta", async () => {
    const armazenamento: ArmazenamentoSnapshot = {
      get: async () => { throw new Error("disco"); },
      put: async () => { throw new Error("disco"); },
      delete: async () => 0
    };
    expect(await new SnapshotsFonte(vi.fn(async () => ok("[1]")), armazenamento).obter(consulta()))
      .toMatchObject({ corpo: "[1]", estado: "fresh" });
    await expect(new SnapshotsFonte(vi.fn(async () => ({ status: 502, corpo: "fora" })), armazenamento).obter(consulta()))
      .rejects.toThrow("fora");
  });
});

const BRT = JSON.stringify({ veiculos: [
  { codigo: "901008", linha: "22", latitude: -23.0, longitude: -43.34, velocidade: 40, dataHora: AGORA - 20_000, direcao: 90 },
  { codigo: "901009", linha: "35", latitude: -22.99, longitude: -43.35, velocidade: 30, dataHora: AGORA - 30_000, direcao: 180 }
] });

describe("mesma saida do caminho antigo", () => {
  it("BRT: frota inteira e linhas pedidas, validando o texto como antes", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const brt = new ConsultasFonte(new SnapshotsFonte(vi.fn(async () => ok(BRT))));
    for (const codigos of [null, ["22"], ["99"]]) {
      const resposta = await brt.consultarBrt(consulta({ url: "https://dados.mobilidade.rio/gps/brt" }), codigos);
      if (!resposta.ok) throw new Error(resposta.erro);
      expect(resposta.resultado).toEqual(parseBrtPayload(BRT, codigos, resposta.observadoEm));
    }
    const invalido = new ConsultasFonte(new SnapshotsFonte(vi.fn(async () => ok("<html>"))));
    expect(await invalido.consultarBrt(consulta(), null)).toEqual({
      ok: false, erro: expect.stringMatching(/resposta upstream invalida/)
    });
  });

  it("nao devolve o texto da origem, so o resultado", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const resposta = await new ConsultasFonte(new SnapshotsFonte(vi.fn(async () => ok(BRT)))).consultarBrt(consulta(), ["22"]);
    expect(resposta).not.toHaveProperty("corpo");
    expect(resposta.ok && resposta.resultado.veiculos).toHaveLength(1);
  });
});

describe("Durable Object real", () => {
  function origem(corpos: Record<string, string>) {
    const chamadas: string[] = [];
    vi.stubGlobal("fetch", vi.fn(async (url: URL | string) => {
      const texto = String(url);
      chamadas.push(texto);
      const chave = Object.keys(corpos).find((prefixo) => texto.includes(prefixo));
      return new Response(chave ? corpos[chave] : "[]", { status: 200 });
    }));
    return chamadas;
  }

  it("responde por RPC, reaproveita o snapshot e grava a copia em disco", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    const chamadas = origem({ "gps/brt": BRT });
    const stub = runtimeEnv.UPSTREAM_COORDINATOR.getByName(`teste-snapshot-${crypto.randomUUID()}`);
    const pedido = consulta({ chaveSnapshot: `brt/${crypto.randomUUID()}` });

    const primeira = await stub.consultarBrt(pedido, ["22"]);
    const segunda = await stub.consultarBrt(pedido, ["35"]);

    expect(primeira).toMatchObject({ ok: true, estado: "fresh", resultado: { fonte: "BRT", falhas: [] } });
    expect(primeira.ok && primeira.resultado.veiculos.map((v) => v.prefixo)).toEqual(["901008"]);
    expect(segunda.ok && segunda.resultado.veiculos.map((v) => v.prefixo)).toEqual(["901009"]);
    expect(chamadas).toHaveLength(1);
    await vi.waitFor(async () => {
      const meta = await runInDurableObject(stub, (objeto: UpstreamCoordinator, estado) =>
        estado.storage.get("ultimo-sucesso:v1:meta"));
      expect(meta).toMatchObject({ partes: 1, caracteres: BRT.length });
    });
  });

  it("/veiculos com o BRT antigo sai pelo Durable Object no formato de sempre", async () => {
    vi.useFakeTimers({ now: AGORA, toFake: ["Date"] });
    // O caminho da /gps/brt, qualquer que seja a chave em producao.
    const envLegado = { ...runtimeEnv, FONTE_BRT: "legado" } as typeof runtimeEnv;
    const chamadas = origem({ "gps/brt": BRT });
    const contexto = { waitUntil: () => undefined, passThroughOnException: () => undefined } as unknown as ExecutionContext;

    const resposta = await worker.fetch(new Request("https://worker/veiculos?brt=22"), envLegado, contexto);
    const corpo = await resposta.json() as {
      veiculos: Veiculo[]; falhas: string[]; statusFontes: Record<string, { estado: string; veiculos: number }>;
    };

    expect(resposta.status).toBe(200);
    expect(corpo.falhas).toEqual([]);
    expect(corpo.veiculos.map((v) => `${v.fonte}:${v.prefixo}:${v.atrasado ?? false}`).sort()).toEqual(["BRT:901008:false"]);
    expect(corpo.statusFontes.BRT).toMatchObject({ estado: "fresh", veiculos: 1 });
    expect(chamadas).toHaveLength(1);
  });
});
