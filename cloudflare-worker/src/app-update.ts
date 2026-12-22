const APP_SCHEMA_VERSION = 1 as const;
const APP_LATEST_KEY = "app:latest" as const;
const APP_RELEASE_PREFIX = "app/releases/" as const;
const MAX_APK_SIZE_BYTES = 150 * 1024 * 1024;
const MAX_VERSION_NAME_LENGTH = 32;
const MAX_NOTES_LENGTH = 500;
const SHA256_RE = /^[a-f0-9]{64}$/;
const APP_APK_PATH_RE = /^\/app\/apk\/([a-f0-9]{64})\.apk$/;

/**
 * Public contract written to CATALOG_STORE at `app:latest`, minus `url`
 * (the Worker derives it from `sha256`, mirroring the GTFS pointer in
 * src/gtfs.ts). The R2 object key is derived from sha256 and is
 * intentionally not stored separately.
 */
export type AppManifest = {
  schemaVersion: typeof APP_SCHEMA_VERSION;
  versionCode: number;
  versionName: string;
  sha256: string;
  size: number;
  minSdk: number;
  publishedAt: string;
  notes: string | null;
};

export type AppManifestPublico = {
  schemaVersion: typeof APP_SCHEMA_VERSION;
  versionCode: number;
  versionName: string;
  sha256: string;
  size: number;
  minSdk: number;
  url: string;
  publishedAt: string;
  notes: string | null;
};

export { APP_LATEST_KEY, APP_RELEASE_PREFIX, APP_SCHEMA_VERSION, MAX_APK_SIZE_BYTES };

export function chaveApk(sha256: string): string {
  return `${APP_RELEASE_PREFIX}${sha256}.apk`;
}

/** GET /app/versao — devolve o ponteiro validado ou 503 controlado. */
export async function rotaAppVersao(env: Env): Promise<Response> {
  const manifesto = await lerManifestoApp(env);
  if (!manifesto) return respostaAppIndisponivel();

  const corpo: AppManifestPublico = {
    schemaVersion: manifesto.schemaVersion,
    versionCode: manifesto.versionCode,
    versionName: manifesto.versionName,
    sha256: manifesto.sha256,
    size: manifesto.size,
    minSdk: manifesto.minSdk,
    url: `/app/apk/${manifesto.sha256}.apk`,
    publishedAt: manifesto.publishedAt,
    notes: manifesto.notes
  };
  return new Response(JSON.stringify(corpo), {
    status: 200,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, max-age=300",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

/**
 * GET /app/baixar — link fixo para o APK mais recente, pensado para o
 * navegador: e o caminho de atualizacao que NAO depende do instalador
 * embutido no app (o app o oferece quando a instalacao automatica falha, e
 * serve para divulgar um unico endereco que nunca muda entre versoes).
 * Redireciona para a URL imutavel por hash; `no-store` para o navegador nunca
 * reaproveitar o destino de uma versao anterior.
 */
export async function rotaAppBaixar(env: Env): Promise<Response> {
  const manifesto = await lerManifestoApp(env);
  if (!manifesto) return respostaAppIndisponivel();
  return new Response(null, {
    status: 302,
    headers: {
      Location: `/app/apk/${manifesto.sha256}.apk`,
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

/**
 * GET/HEAD /app/apk/<sha256>.apk — transmite do R2 pela chave imutavel
 * derivada do sha256 do PATH, nao do ponteiro `app:latest`. Isso e
 * deliberado (mesmo padrao das versoes GTFS em src/gtfs.ts): um download em
 * andamento continua funcionando por hash mesmo que uma publicacao mais nova
 * substitua o ponteiro no meio do caminho, e um rollback nunca precisa
 * reescrever o objeto antigo. A checagem de consistencia de tamanho contra o
 * ponteiro só se aplica quando o sha da URL é o sha ATIVO no momento; para
 * qualquer outro sha (histórico, ou sem ponteiro válido) o Worker confia no
 * tamanho que o próprio R2 relata.
 */
export async function rotaAppApk(request: Request, url: URL, env: Env): Promise<Response> {
  const metodo = request.method;
  const combinacao = APP_APK_PATH_RE.exec(url.pathname);
  if (!combinacao) return semCorpoSeNecessario(respostaAppNaoEncontrado(), metodo);
  const sha256 = combinacao[1];

  if (!env.APP_BUCKET) return semCorpoSeNecessario(respostaAppIndisponivel(), metodo);

  let infoObjeto: R2Object | null;
  try {
    infoObjeto = await env.APP_BUCKET.head(chaveApk(sha256));
  } catch {
    console.error(JSON.stringify({ evento: "app_apk_r2_head_falhou" }));
    return semCorpoSeNecessario(respostaAppIndisponivel(), metodo);
  }
  if (!infoObjeto) return semCorpoSeNecessario(respostaAppNaoEncontrado(), metodo);

  const manifesto = await lerManifestoApp(env);
  if (manifesto && manifesto.sha256 === sha256 && infoObjeto.size !== manifesto.size) {
    console.error(JSON.stringify({ evento: "app_apk_tamanho_inesperado" }));
    return semCorpoSeNecessario(respostaAppIndisponivel(), metodo);
  }

  const total = infoObjeto.size;
  const etag = `"${sha256}"`;

  if (ifNoneMatch(request.headers.get("If-None-Match"), etag)) {
    return new Response(null, { status: 304, headers: cabecalhosApk(etag) });
  }

  if (metodo === "HEAD") {
    const headers = cabecalhosApk(etag);
    headers.set("Content-Length", String(total));
    return new Response(null, { status: 200, headers });
  }

  const faixa = analisarRangeUnico(request.headers.get("Range"), total);
  if (faixa === "insatisfazivel") {
    const headers = cabecalhosApk(etag);
    headers.set("Content-Range", `bytes */${total}`);
    return new Response(null, { status: 416, headers });
  }

  try {
    if (faixa) {
      const objeto = await env.APP_BUCKET.get(chaveApk(sha256), {
        range: { offset: faixa.inicio, length: faixa.fim - faixa.inicio + 1 }
      });
      if (!objeto?.body) return respostaAppNaoEncontrado();
      const headers = cabecalhosApk(etag);
      headers.set("Content-Range", `bytes ${faixa.inicio}-${faixa.fim}/${total}`);
      headers.set("Content-Length", String(faixa.fim - faixa.inicio + 1));
      return new Response(objeto.body, { status: 206, headers });
    }
    const objeto = await env.APP_BUCKET.get(chaveApk(sha256));
    if (!objeto?.body) return respostaAppNaoEncontrado();
    const headers = cabecalhosApk(etag);
    headers.set("Content-Length", String(total));
    return new Response(objeto.body, { status: 200, headers });
  } catch {
    console.error(JSON.stringify({ evento: "app_apk_r2_leitura_falhou" }));
    return respostaAppIndisponivel();
  }
}

export function validarManifestoApp(valor: unknown): AppManifest | null {
  if (!objeto(valor) || valor.schemaVersion !== APP_SCHEMA_VERSION) return null;
  const sha256 = texto(valor.sha256).toLowerCase();
  const versionCode = numeroSeguro(valor.versionCode);
  const size = numeroSeguro(valor.size);
  const minSdk = numeroSeguro(valor.minSdk);
  const versionName = texto(valor.versionName);
  const publishedAt = dataIso(valor.publishedAt);
  const notes = notasOuNulo(valor.notes);
  if (!SHA256_RE.test(sha256)) return null;
  if (!Number.isSafeInteger(versionCode) || versionCode <= 0) return null;
  if (!versionName || versionName.length > MAX_VERSION_NAME_LENGTH) return null;
  if (!Number.isSafeInteger(size) || size <= 0 || size > MAX_APK_SIZE_BYTES) return null;
  if (!Number.isSafeInteger(minSdk) || minSdk <= 0) return null;
  if (!publishedAt) return null;
  if (notes === undefined) return null;
  return { schemaVersion: APP_SCHEMA_VERSION, versionCode, versionName, sha256, size, minSdk, publishedAt, notes };
}

async function lerManifestoApp(env: Env): Promise<AppManifest | null> {
  try {
    const valor = await env.CATALOG_STORE.get<unknown>(APP_LATEST_KEY, "json");
    return validarManifestoApp(valor);
  } catch {
    console.error(JSON.stringify({ evento: "app_manifesto_leitura_falhou" }));
    return null;
  }
}

/**
 * Interpreta `Range: bytes=N-` ou `bytes=N-M` (unico intervalo). Qualquer
 * outra gramatica (multiplos intervalos, sufixo `bytes=-N`, texto invalido)
 * e ignorada e a resposta cai para o corpo inteiro, como servidores tolerantes
 * costumam fazer. Um `M` alem do fim do arquivo e ajustado para o ultimo
 * byte (RFC 7233); so inicio fora dos limites ou fim < inicio e insatisfazivel.
 */
export function analisarRangeUnico(
  valor: string | null,
  total: number
): { inicio: number; fim: number } | "insatisfazivel" | null {
  if (!valor) return null;
  const combinacao = /^bytes=(\d+)-(\d*)$/.exec(valor.trim());
  if (!combinacao) return null;
  const inicio = Number(combinacao[1]);
  if (!Number.isSafeInteger(inicio) || inicio < 0 || inicio >= total) return "insatisfazivel";
  const textoFim = combinacao[2];
  let fim = textoFim === "" ? total - 1 : Number(textoFim);
  if (!Number.isSafeInteger(fim) || fim < inicio) return "insatisfazivel";
  if (fim >= total) fim = total - 1;
  return { inicio, fim };
}

function cabecalhosApk(etag: string): Headers {
  return new Headers({
    "Content-Type": "application/vnd.android.package-archive",
    "Content-Disposition": "attachment; filename=\"riobus-rj.apk\"",
    "Cache-Control": "public, max-age=31536000, immutable",
    ETag: etag,
    "Accept-Ranges": "bytes",
    "X-Content-Type-Options": "nosniff"
  });
}

function ifNoneMatch(valor: string | null, etag: string): boolean {
  if (!valor) return false;
  return valor.split(",").some((candidato) => {
    const item = candidato.trim();
    return item === "*" || item === etag || item === `W/${etag}`;
  });
}

function semCorpoSeNecessario(resposta: Response, metodo: string): Response {
  if (metodo !== "HEAD") return resposta;
  return new Response(null, { status: resposta.status, headers: resposta.headers });
}

function respostaAppIndisponivel(): Response {
  return new Response(JSON.stringify({ schemaVersion: APP_SCHEMA_VERSION, erro: "atualizacao indisponivel" }), {
    status: 503,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

function respostaAppNaoEncontrado(): Response {
  return new Response(JSON.stringify({ schemaVersion: APP_SCHEMA_VERSION, erro: "apk nao encontrado" }), {
    status: 404,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

function objeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function texto(valor: unknown): string {
  return typeof valor === "string" && valor.length <= 4_096 ? valor.trim() : "";
}

function numeroSeguro(valor: unknown): number {
  return typeof valor === "number" ? valor : Number.NaN;
}

function dataIso(valor: unknown): string | null {
  const data = texto(valor);
  if (!data || !Number.isFinite(Date.parse(data))) return null;
  return new Date(data).toISOString();
}

/** `undefined` sinaliza invalido (tipo errado ou tamanho excedido); `null` e valido (sem notas). */
function notasOuNulo(valor: unknown): string | null | undefined {
  if (valor === null) return null;
  if (typeof valor !== "string") return undefined;
  const notas = valor.trim();
  return notas.length <= MAX_NOTES_LENGTH ? notas : undefined;
}
