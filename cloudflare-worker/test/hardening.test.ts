import { afterEach, describe, expect, it, vi } from "vitest";
import { deduplicarBrtPorPrefixo, parseBrtPayload, rumoBrt, type Veiculo } from "../src/vehicle-parser";
import { resultadoJson, tipoJson } from "../src/json-framing";
import worker from "../src/index";
import { AVISO_FONTE_PRIVADA } from "../src/fonte-privada";
import { UpstreamCoordinator } from "../src/upstream-coordinator";
import { env as runtimeEnv } from "cloudflare:workers";
import { runInDurableObject } from "cloudflare:test";
import { coordenadorFalso } from "./coordenador-falso";

describe("framing JSON", () => {
  it("diferencia array vazio válido de texto sem JSON", () => {
    expect(resultadoJson("[]")).toEqual({ encontrado: true, json: "[]" });
    expect(resultadoJson("warning sem payload")).toEqual({ encontrado: false, json: null });
    expect(tipoJson("[]")).toBe("vazio-valido");
    expect(tipoJson("warning sem payload")).toBe("ausente");
  });
});

describe("BRT", () => {
  const veiculo = (prefixo: string, timestampMs: number, ordem: number): Veiculo & { ordem: number } => ({
    prefixo,
    latitude: -22.9,
    longitude: -43.2,
    velocidadeKmh: 10,
    timestampMs,
    linhaCodigo: "10",
    fonte: "BRT",
    ordem
  });

  it("mantém somente o ping mais recente por prefixo", () => {
    const resultado = deduplicarBrtPorPrefixo([
      veiculo("BRT-1", 100, 0),
      veiculo("BRT-1", 200, 1),
      veiculo("BRT-2", 100, 2)
    ]);

    expect(resultado).toHaveLength(2);
    expect(resultado.find((item) => item.prefixo === "BRT-1")?.timestampMs).toBe(200);
  });

  it("descarta veículo sem timestamp em vez de fingir ping atual", () => {
    const resultado = parseBrtPayload(JSON.stringify({ veiculos: [{
      codigo: "BRT-1", linha: "22", latitude: -23.0, longitude: -43.3
    }] }), null, 1_800_000_000_000);

    expect(resultado.veiculos).toEqual([]);
  });
});

describe("rumo do BRT sem o ponto decimal", () => {
  it("divide por 10 o que passa de 360 e mantém o resto", () => {
    expect(rumoBrt(766)).toBeCloseTo(76.6);
    expect(rumoBrt(985)).toBeCloseTo(98.5);
    expect(rumoBrt(267)).toBe(267);
    expect(rumoBrt(360)).toBe(360);
    expect(rumoBrt("181")).toBe(181);
  });

  it("descarta o que não é rumo", () => {
    expect(rumoBrt(" ")).toBeNull();
    expect(rumoBrt("")).toBeNull();
    expect(rumoBrt(undefined)).toBeNull();
    expect(rumoBrt(-5)).toBeNull();
    expect(rumoBrt(1295)).toBeNull();
  });

  it("chega corrigido no veículo", () => {
    const agora = 1_800_000_000_000;
    const resultado = parseBrtPayload(JSON.stringify({ veiculos: [{
      codigo: "901017", linha: "35", latitude: -23.0, longitude: -43.3, dataHora: agora, velocidade: 46, direcao: 674, ignicao: 1
    }] }), null, agora);

    expect(resultado.veiculos[0].direcaoGraus).toBeCloseTo(67.4);
  });
});

describe("fonte privada (DETRO)", () => {
  const env = {
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    UPSTREAM_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    CATALOG_STORE: { get: vi.fn().mockResolvedValue(null) }
  };
  const contexto = () => ({ waitUntil: vi.fn() }) as unknown as ExecutionContext;

  it("pedido de linha do DETRO responde fonte indisponivel, sem chamar nenhuma origem", async () => {
    const buscar = vi.fn();
    const resposta = await worker.fetch(
      new Request("https://worker/veiculos?detro=1536:161010000:415T"),
      { ...env, UPSTREAM_COORDINATOR: { getByName: vi.fn().mockReturnValue({ buscar }) } } as unknown as Env,
      contexto()
    );

    expect(resposta.status).toBe(200);
    const corpo = await resposta.json() as {
      veiculos: unknown[];
      falhas: string[];
      statusFontes: Record<string, { estado: string }>;
    };
    expect(corpo.veiculos).toEqual([]);
    expect(corpo.falhas).toEqual([AVISO_FONTE_PRIVADA]);
    expect(corpo.statusFontes.DETRO.estado).toBe("error");
    expect(buscar).not.toHaveBeenCalled();
  });

  it("catalogo e tracados do DETRO respondem 501", async () => {
    for (const caminho of ["/catalogo", "/rotas/detro?empresa=1536&linha=161010000"]) {
      const resposta = await worker.fetch(new Request(`https://worker${caminho}`), env as unknown as Env, contexto());
      expect(resposta.status).toBe(501);
      expect(await resposta.json()).toEqual({ erro: AVISO_FONTE_PRIVADA });
    }
  });
});

describe("configuração operacional do app", () => {
  afterEach(() => { vi.restoreAllMocks(); });
  const semCache = () => {
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
  };

  it("publica um contrato versionado e cacheável sem consumir o limitador", async () => {
    const limitar = vi.fn().mockResolvedValue({ success: true });
    const env = { REQUEST_RATE_LIMITER: { limit: limitar } } as unknown as Env;
    const contexto = { waitUntil: vi.fn() } as unknown as ExecutionContext;

    semCache();
    const resposta = await worker.fetch(new Request("https://worker/config"), env, contexto);

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("Cache-Control")).toContain("max-age=300");
    expect(await resposta.json()).toEqual({
      schemaVersion: 1,
      recommendedPollingSeconds: 15,
      gtfsMaxAgeDays: 30,
      sources: { sppo: true, brt: true, detro: false },
      minVersionCode: 0,
      features: { projecaoTracado: true },
      message: null
    });
    expect(limitar).not.toHaveBeenCalled();
  });

  it("serve da borda sem ler o catálogo nem o Durable Object", async () => {
    const guardado = new Response(JSON.stringify({ schemaVersion: 1, message: null }), {
      headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "public, max-age=120" }
    });
    vi.spyOn(caches.default, "match").mockResolvedValue(guardado);
    const ler = vi.fn();
    const env = { CATALOG_STORE: { get: ler } } as unknown as Env;

    const resposta = await worker.fetch(new Request("https://worker/config"), env, { waitUntil: vi.fn() } as unknown as ExecutionContext);

    expect(await resposta.json()).toEqual({ schemaVersion: 1, message: null });
    expect(resposta.headers.get("Cache-Control")).toContain("max-age=300");
    expect(ler).not.toHaveBeenCalled();
  });

  it("guarda na borda por 120 s", async () => {
    vi.spyOn(caches.default, "match").mockResolvedValue(undefined);
    const put = vi.spyOn(caches.default, "put").mockResolvedValue(undefined);
    const env = { CATALOG_STORE: { get: vi.fn().mockResolvedValue(null) } } as unknown as Env;

    await worker.fetch(new Request("https://worker/config"), env, { waitUntil: vi.fn() } as unknown as ExecutionContext);

    expect(put).toHaveBeenCalledOnce();
    expect(put.mock.calls[0][1].headers.get("Cache-Control")).toBe("public, max-age=120");
  });
});

describe("compatibilidade do Worker antigo", () => {
  const contexto = (): ExecutionContext => ({ waitUntil: () => {} }) as unknown as ExecutionContext;
  const env = {
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    UPSTREAM_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) },
    UPSTREAM_COORDINATOR: coordenadorFalso(vi.fn().mockResolvedValue({ status: 200, corpo: "[]" })),
    CATALOG_STORE: { get: vi.fn().mockResolvedValue(null) }
  } as unknown as Env;

  it("mantém a raiz antiga com aviso de descontinuação", async () => {
    const resposta = await worker.fetch(new Request("https://worker/?linha=415&slim=1"), env, contexto());
    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("Deprecation")).toBe("true");
    expect(resposta.headers.get("Sunset")).toBe("Wed, 30 Jun 2027 23:59:59 GMT");
    expect(await resposta.json()).toEqual(expect.any(Array));
  });

  it("responde preflight sem consumir o limitador", async () => {
    (env.REQUEST_RATE_LIMITER.limit as ReturnType<typeof vi.fn>).mockClear();
    const resposta = await worker.fetch(new Request("https://worker/?linha=415", { method: "OPTIONS" }), env, contexto());
    expect(resposta.status).toBe(204);
    expect(env.REQUEST_RATE_LIMITER.limit).not.toHaveBeenCalled();
  });
});

describe("coordenação Durable Object", () => {
  it("faz uma única chamada e uma única cobrança para concorrência na mesma chave", async () => {
    const fetchUpstream = vi.fn(async () => new Response("[]", { status: 200 }));
    vi.stubGlobal("fetch", fetchUpstream);
    const consulta = { url: "https://dados.mobilidade.rio/gps/brt", limiteBytes: 1024, chaveRateLimit: "veiculos" };
    const stub = runtimeEnv.UPSTREAM_COORDINATOR.getByName("teste-coordenacao");
    const resultados = await runInDurableObject<UpstreamCoordinator, [
      { status: number; corpo: string }, { status: number; corpo: string }
    ]>(stub, async (objeto) => Promise.all([objeto.buscar(consulta), objeto.buscar(consulta)]));

    expect(resultados).toEqual([{ status: 200, corpo: "[]" }, { status: 200, corpo: "[]" }]);
    expect(fetchUpstream).toHaveBeenCalledTimes(1);
    vi.unstubAllGlobals();
  });

  it("recusa qualquer host fora da lista, inclusive outro Worker da conta", async () => {
    const fetchUpstream = vi.fn();
    vi.stubGlobal("fetch", fetchUpstream);
    const stub = runtimeEnv.UPSTREAM_COORDINATOR.getByName("teste-host-negado");
    const resultado = await runInDurableObject(stub, (objeto) => objeto.buscar({
      url: "https://outro-worker.example/veiculos?sppo=415",
      limiteBytes: 1024,
      chaveRateLimit: "veiculos"
    }));

    expect(resultado.status).toBe(400);
    expect(resultado.corpo).toBe("upstream nao permitido");
    expect(fetchUpstream).not.toHaveBeenCalled();
    vi.unstubAllGlobals();
  });

  it("nao segue redirecionamento nem propaga URL com segredo em erro", async () => {
    const segredo = "11111111-1111-4111-8111-111111111111";
    const fetchUpstream = vi.fn(async () => {
      throw new Error(`falha em https://dados.mobilidade.rio/x?token=${segredo}`);
    });
    vi.stubGlobal("fetch", fetchUpstream);
    const stub = runtimeEnv.UPSTREAM_COORDINATOR.getByName(`teste-segredo-${crypto.randomUUID()}`);
    const resultado = await runInDurableObject(stub, (objeto) => objeto.buscar({
      url: `https://dados.mobilidade.rio/x?token=${segredo}`,
      limiteBytes: 1024,
      chaveRateLimit: "veiculos"
    }));

    expect(resultado).toEqual({ status: 502, corpo: "falha ao consultar upstream" });
    expect(JSON.stringify(resultado)).not.toContain(segredo);
    // O runtime de Workers só aceita "follow" ou "manual"; "error" lança TypeError em produção.
    expect(fetchUpstream).toHaveBeenCalledWith(expect.any(URL), expect.objectContaining({ redirect: "manual" }));
    vi.unstubAllGlobals();
  });

  it("redirecionamento da origem vira falha, sem seguir o destino", async () => {
    const fetchUpstream = vi.fn(async () => new Response(null, {
      status: 302,
      headers: { Location: "https://outro-host.example/x" }
    }));
    vi.stubGlobal("fetch", fetchUpstream);
    const stub = runtimeEnv.UPSTREAM_COORDINATOR.getByName(`teste-redirect-${crypto.randomUUID()}`);
    const resultado = await runInDurableObject(stub, (objeto) => objeto.buscar({
      url: "https://dados.mobilidade.rio/gps/brt",
      limiteBytes: 1024,
      chaveRateLimit: "veiculos:brt"
    }));

    expect(resultado).toEqual({ status: 502, corpo: "upstream redirecionou" });
    expect(fetchUpstream).toHaveBeenCalledTimes(1);
    vi.unstubAllGlobals();
  });
});
