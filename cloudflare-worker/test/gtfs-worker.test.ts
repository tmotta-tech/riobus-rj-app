import { describe, expect, it, vi } from "vitest";
import worker from "../src/index";
import {
  chaveVersao,
  GTFS_STALE_AFTER_DAYS,
  resolverStaleAfterDays,
  rotaGtfsStatus,
  statusPublico,
  validarAtivo,
  type GtfsActiveMetadata
} from "../src/gtfs";
import gtfsFreshnessPolicy from "../config/gtfs-freshness-policy.json";

const sha256 = "a".repeat(64);
const shaAntigo = "b".repeat(64);
const active = (): GtfsActiveMetadata => ({
  schemaVersion: 1,
  sha256,
  size: 8,
  sourceUrl: "https://dados.mobilidade.rio/gtfs/schedule",
  sourceLastModified: "2026-09-20T00:00:00.000Z",
  sourceDateKnown: true,
  validatedAt: "2026-09-21T00:00:00.000Z",
  approvedAt: "2026-09-21T00:00:00.000Z",
  counts: { routes: 1, trips: 2, stops: 3, stopTimes: 4, shapes: 5 }
});

const contexto = (): ExecutionContext => ({ waitUntil: vi.fn() }) as unknown as ExecutionContext;

function ambienteCom(values: Map<string, unknown>, body = "PK\x03\x04zip!") {
  const bytes = new TextEncoder().encode(body);
  const bucket = {
    get: vi.fn(async () => ({
      body: new Response(bytes).body,
      size: bytes.byteLength,
      etag: "r2-etag",
      httpEtag: '"r2-etag"',
      uploaded: new Date("2026-09-21T00:00:00.000Z")
    }))
  };
  const env = {
    CATALOG_STORE: {
      get: vi.fn(async <T>(key: string) => (values.get(key) ?? null) as T | null)
    },
    GTFS_BUCKET: bucket,
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) }
  } as unknown as Env;
  return { env, bucket };
}

/**
 * Simulates R2 holding several immutable version objects at once, keyed by
 * `chaveVersao(sha256)` — the shape rollback relies on: promoting/rolling
 * back only ever rewrites `gtfs:active`, never the R2 objects themselves.
 */
function ambienteComVersoes(values: Map<string, unknown>, corpos: Map<string, string>) {
  const objetos = new Map(
    [...corpos].map(([sha, body]) => [chaveVersao(sha), new TextEncoder().encode(body)])
  );
  const bucket = {
    get: vi.fn(async (chave: string) => {
      const bytes = objetos.get(chave);
      if (!bytes) return null;
      return {
        body: new Response(bytes).body,
        size: bytes.byteLength,
        etag: "r2-etag",
        httpEtag: '"r2-etag"',
        uploaded: new Date("2026-09-21T00:00:00.000Z")
      };
    }),
    delete: vi.fn()
  };
  const env = {
    CATALOG_STORE: {
      get: vi.fn(async <T>(key: string) => (values.get(key) ?? null) as T | null)
    },
    GTFS_BUCKET: bucket,
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) }
  } as unknown as Env;
  return { env, bucket, values };
}

describe("distribuição do GTFS pelo Worker", () => {
  it("serve o objeto versionado em streaming com cabeçalhos e suporta If-None-Match", async () => {
    const values = new Map<string, unknown>([["gtfs:active", active()]]);
    const { env, bucket } = ambienteCom(values);

    const resposta = await worker.fetch(
      new Request("https://worker/gtfs/schedule"),
      env,
      contexto()
    );

    expect(resposta.status).toBe(200);
    expect(new Uint8Array(await resposta.arrayBuffer())).toEqual(
      new TextEncoder().encode("PK\x03\x04zip!")
    );
    expect(resposta.headers.get("Content-Type")).toBe("application/zip");
    expect(resposta.headers.get("Content-Disposition")).toBe('attachment; filename="gtfs.zip"');
    expect(resposta.headers.get("ETag")).toBe(`"${sha256}"`);
    expect(resposta.headers.get("Last-Modified")).toBe("Sun, 20 Sep 2026 00:00:00 GMT");
    expect(bucket.get).toHaveBeenCalledWith(chaveVersao(sha256));
    bucket.get.mockClear();

    const condicional = await worker.fetch(
      new Request("https://worker/gtfs/schedule", { headers: { "If-None-Match": `"${sha256}"` } }),
      env,
      contexto()
    );
    expect(condicional.status).toBe(304);
    expect(condicional.headers.get("Content-Length")).toBeNull();
    expect(await condicional.text()).toBe("");
    // O 304 sai so com o hash do KV: nenhuma leitura no R2.
    expect(bucket.get).not.toHaveBeenCalled();
  });

  it("mantém o ativo intacto e responde indisponível para ponteiro inválido ou objeto ausente", async () => {
    const values = new Map<string, unknown>([["gtfs:active", { schemaVersion: 1, sha256: "nao-hash" }]]);
    const { env, bucket } = ambienteCom(values);

    const resposta = await worker.fetch(new Request("https://worker/gtfs/schedule"), env, contexto());

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ schemaVersion: 1, state: "unavailable" });
    expect(bucket.get).not.toHaveBeenCalled();
    expect(values.get("gtfs:active")).toEqual({ schemaVersion: 1, sha256: "nao-hash" });
  });

  it("publica status sanitizado e não expõe query sensível nem códigos inválidos", async () => {
    const aprovado = active();
    const env = ambienteCom(new Map<string, unknown>([
      ["gtfs:active", { ...aprovado, sourceUrl: `${aprovado.sourceUrl}?token=nao-expor` }],
      ["gtfs:last-check", {
        schemaVersion: 1,
        checkedAt: "2026-09-21T01:00:00Z",
        outcome: "rejected",
        activeSha256: sha256
      }],
      ["gtfs:last-rejection", {
        schemaVersion: 1,
        sha256: "b".repeat(64),
        checkedAt: "2026-09-21T01:00:00Z",
        reasonCodes: ["ROUTE_COVERAGE_REGRESSION", "token=secret", "OK"]
      }]
    ])).env;

    const resposta = await rotaGtfsStatus(env, Date.parse("2026-09-21T02:00:00Z"));
    const status = await resposta.json() as Record<string, unknown>;

    expect(resposta.status).toBe(200);
    expect(status).toMatchObject({
      schemaVersion: 1,
      state: "rejected",
      sha256,
      sourceUrl: "https://dados.mobilidade.rio/gtfs/schedule",
      lastRejectedCandidate: {
        sha256: "b".repeat(64),
        reasonCodes: ["ROUTE_COVERAGE_REGRESSION", "OK"]
      }
    });
    expect(JSON.stringify(status)).not.toContain("nao-expor");
    expect(JSON.stringify(status)).not.toContain("secret");
  });
});

describe("rollback por ponteiro (gtfs:active)", () => {
  it("volta a servir a versão anterior ao reapontar gtfs:active, mantendo o objeto novo intacto no R2", async () => {
    const versaoAntiga = { ...active(), sha256: shaAntigo, size: 9 };
    const versaoNova = { ...active(), sha256, size: 13 };
    const corpos = new Map([
      [shaAntigo, "PK\x03\x04AAAAA"],
      [sha256, "PK\x03\x04NNNNNNNNN"]
    ]);
    const values = new Map<string, unknown>([["gtfs:active", versaoNova]]);
    const { env, bucket } = ambienteComVersoes(values, corpos);

    const respostaB = await worker.fetch(new Request("https://worker/gtfs/schedule"), env, contexto());
    expect(respostaB.status).toBe(200);
    expect(await respostaB.text()).toBe("PK\x03\x04NNNNNNNNN");
    expect(respostaB.headers.get("ETag")).toBe(`"${sha256}"`);

    // Rollback: aponta gtfs:active de volta para o SHA anterior. Nenhuma
    // escrita no R2 acontece; o objeto novo continua acessível por sua chave.
    values.set("gtfs:active", versaoAntiga);

    const respostaA = await worker.fetch(new Request("https://worker/gtfs/schedule"), env, contexto());
    expect(respostaA.status).toBe(200);
    expect(await respostaA.text()).toBe("PK\x03\x04AAAAA");
    expect(respostaA.headers.get("ETag")).toBe(`"${shaAntigo}"`);

    const status = await (await rotaGtfsStatus(env, Date.parse("2026-09-21T00:00:00Z"))).json() as Record<string, unknown>;
    expect(status).toMatchObject({ state: "fresh", sha256: shaAntigo });

    expect(bucket.delete).not.toHaveBeenCalled();
    const objetoNovoAindaExiste = await env.GTFS_BUCKET.get(chaveVersao(sha256));
    expect(objetoNovoAindaExiste).not.toBeNull();
  });

  it("uma rejeição registrada não altera o que /gtfs/schedule serve", async () => {
    const values = new Map<string, unknown>([
      ["gtfs:active", active()],
      ["gtfs:last-rejection", {
        schemaVersion: 1,
        sha256: shaAntigo,
        checkedAt: "2026-09-21T01:00:00Z",
        reasonCodes: ["ROUTE_COVERAGE_REGRESSION"]
      }]
    ]);
    const { env } = ambienteCom(values);

    const resposta = await worker.fetch(new Request("https://worker/gtfs/schedule"), env, contexto());
    expect(resposta.status).toBe(200);
    expect(await resposta.text()).toBe("PK\x03\x04zip!");
    expect(resposta.headers.get("ETag")).toBe(`"${sha256}"`);
  });
});

describe("correlação de gtfs:last-check no estado público", () => {
  it("ignora um lastCheck cujo activeSha256 não corresponde mais ao ativo atual (expõe consistent:false)", async () => {
    const ativo = active();
    const env = ambienteCom(new Map<string, unknown>([
      ["gtfs:active", ativo],
      ["gtfs:last-check", {
        schemaVersion: 1,
        checkedAt: "2026-09-21T01:00:00Z",
        outcome: "rejected",
        activeSha256: shaAntigo
      }]
    ])).env;

    const status = await (await rotaGtfsStatus(env, Date.parse(ativo.sourceLastModified as string))).json() as Record<string, unknown>;
    expect(status.state).toBe("fresh");
    expect(status.lastCheck).toMatchObject({ outcome: "rejected", consistent: false });
  });

  it("não declara 'rejected' quando o sha rejeitado é igual ao ativo (não é uma regressão real)", () => {
    const ativo = active();
    const ultimaVerificacao = { schemaVersion: 1 as const, checkedAt: "2026-09-21T01:00:00Z", outcome: "rejected" as const, activeSha256: ativo.sha256 };
    const ultimaRejeicao = { schemaVersion: 1 as const, sha256: ativo.sha256, checkedAt: "2026-09-21T01:00:00Z", reasonCodes: ["X"] };
    const status = statusPublico(ativo, ultimaVerificacao, ultimaRejeicao, Date.parse(ativo.sourceLastModified as string));
    expect(status.state).not.toBe("rejected");
  });

  it("declara 'rejected' apenas quando o lastCheck é consistente com o ativo e o candidato rejeitado difere dele", () => {
    const ativo = active();
    const ultimaVerificacao = { schemaVersion: 1 as const, checkedAt: "2026-09-21T01:00:00Z", outcome: "rejected" as const, activeSha256: ativo.sha256 };
    const ultimaRejeicao = { schemaVersion: 1 as const, sha256: shaAntigo, checkedAt: "2026-09-21T01:00:00Z", reasonCodes: ["X"] };
    const status = statusPublico(ativo, ultimaVerificacao, ultimaRejeicao, Date.parse(ativo.sourceLastModified as string));
    expect(status.state).toBe("rejected");
  });
});

describe("contentState (aditivo, independente de 'rejected')", () => {
  it("expõe contentState 'stale' mesmo quando state é 'rejected' (rejected não escondia mais o conteúdo velho)", () => {
    const ativoAntigo = { ...active(), sourceLastModified: "2026-01-01T00:00:00.000Z" };
    const ultimaVerificacao = {
      schemaVersion: 1 as const,
      checkedAt: "2026-09-21T01:00:00Z",
      outcome: "rejected" as const,
      activeSha256: ativoAntigo.sha256
    };
    const ultimaRejeicao = { schemaVersion: 1 as const, sha256: shaAntigo, checkedAt: "2026-09-21T01:00:00Z", reasonCodes: ["X"] };
    const status = statusPublico(ativoAntigo, ultimaVerificacao, ultimaRejeicao, Date.parse("2026-09-21T12:00:00Z"));
    expect(status.state).toBe("rejected");
    expect(status.contentState).toBe("stale");
  });

  it("expõe contentState 'fresh' junto de state 'fresh' quando não há rejeição correlacionada", () => {
    const ativo = active();
    const status = statusPublico(ativo, null, null, Date.parse(ativo.sourceLastModified as string));
    expect(status.state).toBe("fresh");
    expect(status.contentState).toBe("fresh");
  });

  it("só é null quando state é 'unavailable'", () => {
    const status = statusPublico(null, null, null, Date.now());
    expect(status.state).toBe("unavailable");
    expect(status.contentState).toBeNull();
  });
});

describe("frescor sem fallback para approvedAt (Bloqueio 2)", () => {
  it("marca 'stale' quando sourceLastModified é null mesmo com approvedAt recente", () => {
    const agora = Date.parse("2026-09-21T12:00:00Z");
    const semDataOrigem = { ...active(), sourceLastModified: null, sourceDateKnown: false, approvedAt: new Date(agora).toISOString() };
    expect(statusPublico(semDataOrigem, null, null, agora).state).toBe("stale");
  });

  it("marca 'fresh' quando sourceLastModified é conhecida e recente", () => {
    const agora = Date.parse("2026-09-21T00:00:00Z");
    const ativo = { ...active(), sourceLastModified: "2026-09-15T00:00:00.000Z" };
    expect(statusPublico(ativo, null, null, agora).state).toBe("fresh");
  });
});

describe("janela unica de frescor (Worker deriva de config/gtfs-freshness-policy.json)", () => {
  it("usa exatamente o mesmo staleAfterDays da politica versionada consumida pelo auditor do CI", () => {
    expect(GTFS_STALE_AFTER_DAYS).toBe(gtfsFreshnessPolicy.staleAfterDays);
  });

  it("aceita um numero positivo finito vindo da politica", () => {
    expect(resolverStaleAfterDays({ staleAfterDays: 45 })).toBe(45);
    expect(resolverStaleAfterDays({ staleAfterDays: 0.5 })).toBe(0.5);
  });

  it("cai no fallback fail-safe (30 dias) quando a politica esta ausente, malformada ou invalida", () => {
    const casosInvalidos = [
      null,
      undefined,
      "45",
      {},
      { staleAfterDays: "45" },
      { staleAfterDays: 0 },
      { staleAfterDays: -1 },
      { staleAfterDays: NaN },
      { staleAfterDays: Infinity },
      { staleAfterDays: null }
    ];
    for (const invalido of casosInvalidos) {
      expect(resolverStaleAfterDays(invalido)).toBe(30);
    }
  });

  it("permanece 'fresh' bem dentro da janela e passa a 'stale' apenas depois dela (limite exato)", () => {
    const staleAfterMs = GTFS_STALE_AFTER_DAYS * 24 * 60 * 60 * 1_000;
    const aprovacao = Date.parse("2026-08-08T00:56:00Z");
    const noLimite = aprovacao + staleAfterMs;
    const umMsDepoisDoLimite = noLimite + 1;
    const ativo = { ...active(), sourceLastModified: new Date(aprovacao).toISOString() };
    expect(statusPublico(ativo, null, null, noLimite).state).toBe("fresh");
    expect(statusPublico(ativo, null, null, umMsDepoisDoLimite).state).toBe("stale");
  });
});

describe("contrato do ponteiro GTFS", () => {
  it("exige versão, hash, metadados de origem, datas e contagens completas", () => {
    expect(validarAtivo(active())).toEqual(active());
    expect(validarAtivo({ ...active(), counts: { routes: 1 } })).toBeNull();
    expect(validarAtivo({ ...active(), sourceUrl: "http://inseguro.example/gtfs.zip" })).toBeNull();
  });

  it("calcula stale pela data de origem antes da aprovação e não altera metadados", () => {
    const antigo = {
      ...active(),
      sourceLastModified: "2026-08-01T00:00:00.000Z",
      approvedAt: "2026-09-21T00:00:00.000Z"
    };
    expect(statusPublico(antigo, null, null, Date.parse("2026-09-21T00:00:00Z")).state).toBe("stale");
  });
});
