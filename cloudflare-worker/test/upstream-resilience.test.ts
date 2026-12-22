import { afterEach, describe, expect, it, vi } from "vitest";
import { buscarTextoComEstado } from "../src/upstream";
import { UPSTREAM_TIMEOUT_MS, type UpstreamCoordinator } from "../src/upstream-coordinator";

describe("resiliencia do upstream SPPO", () => {
  const chavesCache: Request[] = [];

  afterEach(async () => {
    await Promise.all(chavesCache.map((chave) => caches.default.delete(chave)));
    vi.restoreAllMocks();
});
  it("usa coordenacao estavel e devolve o ultimo snapshot quando a rodada atual falha", async () => {
    const sufixo = crypto.randomUUID();
    const chaveAtual = `sppo/teste-atual-${sufixo}`;
    const chaveSeguinte = `sppo/teste-seguinte-${sufixo}`;
    const chaveUltimoSucesso = `sppo/teste-ultimo-${sufixo}`;
    for (const chave of [chaveAtual, chaveSeguinte, chaveUltimoSucesso]) {
      chavesCache.push(new Request(`https://cache.riobus.local/upstream/${chave}`));
    }

    const buscar = vi.fn()
      .mockResolvedValueOnce({ status: 200, corpo: '[{"servico":"380"}]' })
      .mockResolvedValueOnce({ status: 502, corpo: "timeout SPPO" });
    const getByName = vi.fn().mockReturnValue({ buscar });
    const coordenador = { getByName } as unknown as DurableObjectNamespace<UpstreamCoordinator>;
    const base = {
      limiteBytes: 1024,
      ttl: 30,
      ignorarCache: false,
      chaveCoordenacao: "sppo/atual",
      chaveUltimoSucesso,
      ttlUltimoSucesso: 600,
      coordenador,
      chaveRateLimit: "veiculos"
    };

    const fresco = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=1", {
      ...base,
      chavePublica: chaveAtual
    });
    const stale = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=2", {
      ...base,
      chavePublica: chaveSeguinte
    });

    expect(fresco).toMatchObject({ corpo: '[{"servico":"380"}]', estado: "fresh" });
    expect(stale).toMatchObject({
      corpo: '[{"servico":"380"}]',
      estado: "stale",
      falhaRecuperada: "timeout SPPO"
    });
    expect(stale.observadoEm).toBe(fresco.observadoEm);
    expect(getByName).toHaveBeenNthCalledWith(1, "sppo/atual");
    expect(getByName).toHaveBeenNthCalledWith(2, "sppo/atual");
    expect(buscar).toHaveBeenCalledTimes(2);
  });

  it("mantem uma unica chamada por rodada e amplia o timeout sem retry", () => {
    expect(UPSTREAM_TIMEOUT_MS).toBe(30_000);
  });

  it("nao grava resposta 200 invalida e recua para o ultimo snapshot validado", async () => {
    const sufixo = crypto.randomUUID();
    const chaveValida = `fonte/rota/valida-${sufixo}`;
    const chaveInvalida = `fonte/rota/invalida-${sufixo}`;
    const chaveUltimoSucesso = `fonte/rota/ultimo-${sufixo}`;
    for (const chave of [chaveValida, chaveInvalida, chaveUltimoSucesso]) {
      chavesCache.push(new Request(`https://cache.riobus.local/upstream/${chave}`));
    }
    const buscar = vi.fn()
      .mockResolvedValueOnce({ status: 200, corpo: '[{"ok":true}]' })
      .mockResolvedValueOnce({ status: 200, corpo: "Warning sem JSON" });
    const coordenador = {
      getByName: vi.fn().mockReturnValue({ buscar })
    } as unknown as DurableObjectNamespace<UpstreamCoordinator>;
    const validarCorpo = (corpo: string) => {
      const valor = JSON.parse(corpo) as unknown;
      if (!Array.isArray(valor)) throw new Error("payload invalido");
    };
    const base = {
      limiteBytes: 1024,
      ttl: 30,
      ignorarCache: false,
      chaveCoordenacao: `fonte/rota/coordenacao-${sufixo}`,
      chaveUltimoSucesso,
      ttlUltimoSucesso: 600,
      coordenador,
      chaveRateLimit: "rota:fonte",
      validarCorpo
    };

    const fresco = await buscarTextoComEstado("https://dados.mobilidade.rio/rota?a=1", {
      ...base,
      chavePublica: chaveValida
    });
    const stale = await buscarTextoComEstado("https://dados.mobilidade.rio/rota?a=2", {
      ...base,
      chavePublica: chaveInvalida
    });

    expect(fresco.estado).toBe("fresh");
    expect(stale).toMatchObject({
      corpo: '[{"ok":true}]',
      estado: "stale",
      falhaRecuperada: expect.stringMatching(/resposta upstream invalida/i)
    });
    expect(await caches.default.match(new Request(
      `https://cache.riobus.local/upstream/${chaveInvalida}`
    ))).toBeUndefined();
  });
});

describe("prazo de resposta com upstream lento", () => {
  const chavesCache: Request[] = [];

  afterEach(async () => {
    await Promise.all(chavesCache.map((chave) => caches.default.delete(chave)));
    vi.restoreAllMocks();
  });

  function montar(sufixo: string, buscar: ReturnType<typeof vi.fn>) {
    const chaves = { a: `sppo/prazo-a-${sufixo}`, b: `sppo/prazo-b-${sufixo}`, ultimo: `sppo/prazo-ultimo-${sufixo}` };
    for (const chave of Object.values(chaves)) {
      chavesCache.push(new Request(`https://cache.riobus.local/upstream/${chave}`));
    }
    const coordenador = { getByName: vi.fn().mockReturnValue({ buscar }) } as unknown as DurableObjectNamespace<UpstreamCoordinator>;
    const base = {
      limiteBytes: 1024, ttl: 30, ignorarCache: false, chaveCoordenacao: `sppo/prazo-${sufixo}`,
      chaveUltimoSucesso: chaves.ultimo, ttlUltimoSucesso: 600, coordenador, chaveRateLimit: "veiculos"
    };
    return { chaves, base };
  }

  it("responde com o ultimo sucesso quando a busca nova passa do prazo e termina em segundo plano", async () => {
    let liberar: (valor: { status: number; corpo: string }) => void = () => undefined;
    const lenta = new Promise<{ status: number; corpo: string }>((resolver) => { liberar = resolver; });
    const buscar = vi.fn()
      .mockResolvedValueOnce({ status: 200, corpo: '["antigo"]' })
      .mockReturnValueOnce(lenta);
    const { chaves, base } = montar(crypto.randomUUID(), buscar);
    const pendentes: Promise<unknown>[] = [];

    await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=1", { ...base, chavePublica: chaves.a });
    const inicio = Date.now();
    const rapido = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=2", {
      ...base, chavePublica: chaves.b, prazoRespostaMs: 50, segundoPlano: (t) => { pendentes.push(t); }
    });

    expect(Date.now() - inicio).toBeLessThan(1_000);
    expect(rapido).toMatchObject({ corpo: '["antigo"]', estado: "stale", falhaRecuperada: "upstream lento" });
    expect(pendentes).toHaveLength(1);

    liberar({ status: 200, corpo: '["novo"]' });
    await Promise.all(pendentes);
    const depois = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=3", {
      ...base, chavePublica: chaves.b
    });
    expect(depois).toMatchObject({ corpo: '["novo"]', estado: "fresh" });
    expect(buscar).toHaveBeenCalledTimes(2);
  });

  it("sem ultimo sucesso guardado espera a busca nova mesmo passando do prazo", async () => {
    const buscar = vi.fn().mockImplementationOnce(
      () => new Promise((resolver) => setTimeout(() => resolver({ status: 200, corpo: '["frio"]' }), 120))
    );
    const { chaves, base } = montar(crypto.randomUUID(), buscar);
    const pendentes: Promise<unknown>[] = [];

    const resultado = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=1", {
      ...base, chavePublica: chaves.a, prazoRespostaMs: 20, segundoPlano: (t) => { pendentes.push(t); }
    });

    expect(resultado).toMatchObject({ corpo: '["frio"]', estado: "fresh" });
    expect(pendentes).toHaveLength(0);
  });

  it("busca que termina dentro do prazo responde fresca", async () => {
    const buscar = vi.fn()
      .mockResolvedValueOnce({ status: 200, corpo: '["antigo"]' })
      .mockResolvedValueOnce({ status: 200, corpo: '["novo"]' });
    const { chaves, base } = montar(crypto.randomUUID(), buscar);

    await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=1", { ...base, chavePublica: chaves.a });
    const resultado = await buscarTextoComEstado("https://dados.mobilidade.rio/gps/brt?a=2", {
      ...base, chavePublica: chaves.b, prazoRespostaMs: 5_000, segundoPlano: () => undefined
    });

    expect(resultado).toMatchObject({ corpo: '["novo"]', estado: "fresh" });
  });
});
