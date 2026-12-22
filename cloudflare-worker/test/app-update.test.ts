import { describe, expect, it, vi } from "vitest";
import worker, { chaveLimiteAppApk } from "../src/index";
import {
  analisarRangeUnico,
  APP_LATEST_KEY,
  chaveApk,
  rotaAppVersao,
  validarManifestoApp,
  type AppManifest
} from "../src/app-update";

const sha256 = "a".repeat(64);
const shaOutro = "b".repeat(64);

const manifesto = (): AppManifest => ({
  schemaVersion: 1,
  versionCode: 7,
  versionName: "1.5.0",
  sha256,
  size: 8,
  minSdk: 24,
  publishedAt: "2026-09-22T12:00:00.000Z",
  notes: "Correções de estabilidade."
});

const contexto = (): ExecutionContext => ({ waitUntil: vi.fn() }) as unknown as ExecutionContext;

function ambienteCom(valores: Map<string, unknown>, corpo = "PK\x03\x04apk!") {
  const bytes = new TextEncoder().encode(corpo);
  const bucket = {
    head: vi.fn(async () => ({
      key: chaveApk(sha256),
      size: bytes.byteLength,
      etag: "r2-etag",
      httpEtag: '"r2-etag"',
      uploaded: new Date("2026-09-22T12:00:00.000Z")
    })),
    get: vi.fn(async (_chave: string, opcoes?: { range?: { offset: number; length: number } }) => {
      if (opcoes?.range) {
        const { offset, length } = opcoes.range;
        const fatia = bytes.slice(offset, offset + length);
        return {
          body: new Response(fatia).body,
          size: fatia.byteLength,
          etag: "r2-etag",
          httpEtag: '"r2-etag"',
          uploaded: new Date("2026-09-22T12:00:00.000Z")
        };
      }
      return {
        body: new Response(bytes).body,
        size: bytes.byteLength,
        etag: "r2-etag",
        httpEtag: '"r2-etag"',
        uploaded: new Date("2026-09-22T12:00:00.000Z")
      };
    })
  };
  const env = {
    CATALOG_STORE: {
      get: vi.fn(async <T>(chave: string) => (valores.get(chave) ?? null) as T | null)
    },
    APP_BUCKET: bucket,
    REQUEST_RATE_LIMITER: { limit: vi.fn().mockResolvedValue({ success: true }) }
  } as unknown as Env;
  return { env, bucket };
}

describe("validarManifestoApp", () => {
  it("aceita um manifesto valido e normaliza o sha256 para minusculo", () => {
    const validado = validarManifestoApp({ ...manifesto(), sha256: sha256.toUpperCase() });
    expect(validado).toEqual(manifesto());
  });

  it("aceita notes nulo", () => {
    const validado = validarManifestoApp({ ...manifesto(), notes: null });
    expect(validado?.notes).toBeNull();
  });

  for (const [motivo, alteracao] of [
    ["schemaVersion errado", { schemaVersion: 2 }],
    ["sha256 malformado", { sha256: "nao-hash" }],
    ["versionCode zero", { versionCode: 0 }],
    ["versionCode negativo", { versionCode: -1 }],
    ["versionCode fracionario", { versionCode: 1.5 }],
    ["versionName vazio", { versionName: "" }],
    ["versionName maior que 32", { versionName: "x".repeat(33) }],
    ["size zero", { size: 0 }],
    ["size negativo", { size: -1 }],
    ["size acima de 150 MiB", { size: 150 * 1024 * 1024 + 1 }],
    ["minSdk zero", { minSdk: 0 }],
    ["publishedAt invalido", { publishedAt: "nao-e-data" }],
    ["notes tipo errado", { notes: 123 }],
    ["notes acima de 500 caracteres", { notes: "x".repeat(501) }]
  ] as const) {
    it(`rejeita ${motivo}`, () => {
      expect(validarManifestoApp({ ...manifesto(), ...alteracao })).toBeNull();
    });
  }

  it("rejeita valores que nao sao objeto", () => {
    expect(validarManifestoApp(null)).toBeNull();
    expect(validarManifestoApp("string")).toBeNull();
    expect(validarManifestoApp([1, 2, 3])).toBeNull();
  });
});

describe("analisarRangeUnico", () => {
  const total = 100;

  it("retorna null quando nao ha cabecalho Range", () => {
    expect(analisarRangeUnico(null, total)).toBeNull();
  });

  it("interpreta bytes=N- como aberto ate o fim", () => {
    expect(analisarRangeUnico("bytes=10-", total)).toEqual({ inicio: 10, fim: 99 });
  });

  it("interpreta bytes=N-M", () => {
    expect(analisarRangeUnico("bytes=10-19", total)).toEqual({ inicio: 10, fim: 19 });
  });

  it("ajusta M alem do fim do arquivo para o ultimo byte (RFC 7233)", () => {
    expect(analisarRangeUnico("bytes=10-99999", total)).toEqual({ inicio: 10, fim: 99 });
  });

  it("e insatisfazivel quando o inicio esta fora dos limites", () => {
    expect(analisarRangeUnico("bytes=100-", total)).toBe("insatisfazivel");
    expect(analisarRangeUnico("bytes=500-600", total)).toBe("insatisfazivel");
  });

  it("e insatisfazivel quando o fim e menor que o inicio", () => {
    expect(analisarRangeUnico("bytes=50-10", total)).toBe("insatisfazivel");
  });

  it("ignora gramaticas nao suportadas (multiplos intervalos, sufixo, texto invalido)", () => {
    expect(analisarRangeUnico("bytes=0-9,20-29", total)).toBeNull();
    expect(analisarRangeUnico("bytes=-50", total)).toBeNull();
    expect(analisarRangeUnico("nao-e-range", total)).toBeNull();
  });
});

describe("GET /app/versao", () => {
  it("devolve o manifesto publico com url derivada e cache de 5 minutos", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await rotaAppVersao(env);
    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("Cache-Control")).toBe("public, max-age=300");
    expect(await resposta.json()).toEqual({
      schemaVersion: 1,
      versionCode: 7,
      versionName: "1.5.0",
      sha256,
      size: 8,
      minSdk: 24,
      url: `/app/apk/${sha256}.apk`,
      publishedAt: "2026-09-22T12:00:00.000Z",
      notes: "Correções de estabilidade."
    });
  });

  it("responde 503 com no-store quando o ponteiro esta ausente", async () => {
    const { env } = ambienteCom(new Map());
    const resposta = await rotaAppVersao(env);
    expect(resposta.status).toBe(503);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    expect(await resposta.json()).toEqual({ schemaVersion: 1, erro: "atualizacao indisponivel" });
  });

  it("responde 503 quando o ponteiro e invalido", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, { schemaVersion: 1, sha256: "invalido" }]]));
    const resposta = await rotaAppVersao(env);
    expect(resposta.status).toBe(503);
  });

  it("nao consome o limitador de requisicoes ao passar por index.ts", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request("https://worker/app/versao"), env, contexto());
    expect(resposta.status).toBe(200);
    expect(env.REQUEST_RATE_LIMITER.limit).not.toHaveBeenCalled();
  });
});

describe("GET /app/baixar", () => {
  it("redireciona para o APK ativo sem cache e sem consumir o limitador", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request("https://worker.test/app/baixar"), env, contexto());
    expect(resposta.status).toBe(302);
    expect(resposta.headers.get("Location")).toBe(`/app/apk/${sha256}.apk`);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    expect(bucket.head).not.toHaveBeenCalled();
    expect(env.REQUEST_RATE_LIMITER.limit).not.toHaveBeenCalled();
  });

  it("responde 503 quando nao ha versao publicada", async () => {
    const { env } = ambienteCom(new Map());
    const resposta = await worker.fetch(new Request("https://worker.test/app/baixar"), env, contexto());
    expect(resposta.status).toBe(503);
  });
});

describe("GET/HEAD /app/apk/<sha256>.apk", () => {
  it("usa um balde estavel por IP, independente do hash da URL", () => {
    expect(chaveLimiteAppApk(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { "CF-Connecting-IP": "203.0.113.10" }
    }))).toBe("app-apk:ip:203.0.113.10");
    expect(chaveLimiteAppApk(new Request(`https://worker/app/apk/${shaOutro}.apk`)))
      .toBe("app-apk:ip:sem-ip");
  });

  it("transmite o APK inteiro com os cabecalhos do contrato", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { "CF-Connecting-IP": "203.0.113.10" }
    }), env, contexto());

    expect(resposta.status).toBe(200);
    expect(new Uint8Array(await resposta.arrayBuffer())).toEqual(new TextEncoder().encode("PK\x03\x04apk!"));
    expect(resposta.headers.get("Content-Type")).toBe("application/vnd.android.package-archive");
    expect(resposta.headers.get("Content-Disposition")).toBe('attachment; filename="riobus-rj.apk"');
    expect(resposta.headers.get("ETag")).toBe(`"${sha256}"`);
    expect(resposta.headers.get("Cache-Control")).toBe("public, max-age=31536000, immutable");
    expect(resposta.headers.get("Accept-Ranges")).toBe("bytes");
    expect(resposta.headers.get("Content-Length")).toBe("8");
    expect(bucket.head).toHaveBeenCalledWith(chaveApk(sha256));
    expect(env.REQUEST_RATE_LIMITER.limit).toHaveBeenCalledWith({ key: "app-apk:ip:203.0.113.10" });
  });

  it("bloqueia antes de qualquer head/get do R2 quando a cota por IP termina", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (env.REQUEST_RATE_LIMITER.limit as ReturnType<typeof vi.fn>).mockResolvedValue({ success: false });
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${shaOutro}.apk`, {
      headers: {
        "CF-Connecting-IP": "198.51.100.20",
        "If-None-Match": `"${shaOutro}"`,
        Range: "bytes=0-1"
      }
    }), env, contexto());

    expect(resposta.status).toBe(429);
    expect(resposta.headers.get("Retry-After")).toBe("60");
    expect(await resposta.json()).toEqual({ erro: "limite temporario atingido" });
    expect(env.REQUEST_RATE_LIMITER.limit).toHaveBeenCalledWith({ key: "app-apk:ip:198.51.100.20" });
    expect(bucket.head).not.toHaveBeenCalled();
    expect(bucket.get).not.toHaveBeenCalled();
  });

  it("aplica a mesma cota ao HEAD sem consultar o R2 nem enviar corpo", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (env.REQUEST_RATE_LIMITER.limit as ReturnType<typeof vi.fn>).mockResolvedValue({ success: false });
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      method: "HEAD",
      headers: { "CF-Connecting-IP": "198.51.100.21" }
    }), env, contexto());

    expect(resposta.status).toBe(429);
    expect(await resposta.text()).toBe("");
    expect(bucket.head).not.toHaveBeenCalled();
    expect(bucket.get).not.toHaveBeenCalled();
  });

  it("responde HEAD sem corpo mas com os mesmos cabecalhos", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, { method: "HEAD" }), env, contexto());
    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("Content-Length")).toBe("8");
    expect(resposta.headers.get("ETag")).toBe(`"${sha256}"`);
    expect(await resposta.text()).toBe("");
    expect(env.REQUEST_RATE_LIMITER.limit).toHaveBeenCalledWith({ key: "app-apk:ip:sem-ip" });
  });

  it("responde 304 quando If-None-Match bate com o ETag", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { "If-None-Match": `"${sha256}"` }
    }), env, contexto());
    expect(resposta.status).toBe(304);
    expect(await resposta.text()).toBe("");
    expect(env.REQUEST_RATE_LIMITER.limit).toHaveBeenCalledWith({ key: "app-apk:ip:sem-ip" });
  });

  it("suporta Range de um unico intervalo com 206 e Content-Range", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { Range: "bytes=3-5" }
    }), env, contexto());
    expect(resposta.status).toBe(206);
    expect(resposta.headers.get("Content-Range")).toBe("bytes 3-5/8");
    expect(resposta.headers.get("Content-Length")).toBe("3");
    expect(await resposta.text()).toBe("\x04ap");
    expect(env.REQUEST_RATE_LIMITER.limit).toHaveBeenCalledWith({ key: "app-apk:ip:sem-ip" });
  });

  it("suporta Range aberto bytes=N- para retomar download", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { Range: "bytes=5-" }
    }), env, contexto());
    expect(resposta.status).toBe(206);
    expect(resposta.headers.get("Content-Range")).toBe("bytes 5-7/8");
    expect(resposta.headers.get("Content-Length")).toBe("3");
  });

  it("responde 416 quando o intervalo pedido e insatisfazivel", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, {
      headers: { Range: "bytes=100-200" }
    }), env, contexto());
    expect(resposta.status).toBe(416);
    expect(resposta.headers.get("Content-Range")).toBe("bytes */8");
    expect(await resposta.text()).toBe("");
  });

  it("responde 404 para um caminho com sha invalido", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request("https://worker/app/apk/nao-e-um-sha.apk"), env, contexto());
    expect(resposta.status).toBe(404);
    expect(bucket.head).not.toHaveBeenCalled();
  });

  it("responde 404 quando o objeto nao existe no R2", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (bucket.head as ReturnType<typeof vi.fn>).mockResolvedValueOnce(null);
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`), env, contexto());
    expect(resposta.status).toBe(404);
  });

  it("responde 503 quando o R2 falha na leitura de metadados (head)", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (bucket.head as ReturnType<typeof vi.fn>).mockRejectedValueOnce(new Error("boom"));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`), env, contexto());
    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toEqual({ schemaVersion: 1, erro: "atualizacao indisponivel" });
  });

  it("responde 503 quando o R2 falha ao transmitir o corpo", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (bucket.get as ReturnType<typeof vi.fn>).mockRejectedValueOnce(new Error("boom"));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`), env, contexto());
    expect(resposta.status).toBe(503);
  });

  it("responde 503 quando o tamanho do objeto ativo diverge do ponteiro", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (bucket.head as ReturnType<typeof vi.fn>).mockResolvedValueOnce({
      key: chaveApk(sha256), size: 999, etag: "r2-etag", httpEtag: '"r2-etag"', uploaded: new Date()
    });
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`), env, contexto());
    expect(resposta.status).toBe(503);
  });

  it("nao aplica a checagem de tamanho do ponteiro a um sha que nao e o ativo", async () => {
    const { env, bucket } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    (bucket.head as ReturnType<typeof vi.fn>).mockResolvedValueOnce({
      key: chaveApk(shaOutro), size: 999, etag: "r2-etag", httpEtag: '"r2-etag"', uploaded: new Date()
    });
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${shaOutro}.apk`), env, contexto());
    expect(resposta.status).toBe(200);
  });

  it("responde 405 para metodos diferentes de GET/HEAD", async () => {
    const { env } = ambienteCom(new Map([[APP_LATEST_KEY, manifesto()]]));
    const resposta = await worker.fetch(new Request(`https://worker/app/apk/${sha256}.apk`, { method: "POST" }), env, contexto());
    expect(resposta.status).toBe(405);
    expect(resposta.headers.get("Allow")).toBe("GET, HEAD");
    expect(env.REQUEST_RATE_LIMITER.limit).not.toHaveBeenCalled();
  });
});
