import gtfsFreshnessPolicy from "../config/gtfs-freshness-policy.json";

const GTFS_SCHEMA_VERSION = 1 as const;
const GTFS_ACTIVE_KEY = "gtfs:active" as const;
const GTFS_LAST_CHECK_KEY = "gtfs:last-check" as const;
const GTFS_LAST_REJECTION_KEY = "gtfs:last-rejection" as const;
const GTFS_VERSION_PREFIX = "gtfs/versions/" as const;
const MAX_GTFS_SIZE_BYTES = 256 * 1024 * 1024;

/**
 * Single freshness window shared with the CI auditor (Bloqueio "janelas de
 * frescor divergentes"): both the Worker's `stale` classification here and
 * `scripts/gtfs-audit.mjs`'s `SOURCE_STALE` warning derive from the same
 * versioned `config/gtfs-freshness-policy.json`, so they can never drift
 * apart again the way 30 (Worker) vs 45 (auditor) days did.
 *
 * Validated at module load, fail-safe rather than fail-closed: this Worker
 * also serves unrelated routes (vehicles, alerts, catalog), so throwing here
 * would take the whole Worker down for a GTFS-only config mistake - too
 * large a blast radius for what is only ever an informational `stale`/
 * `fresh` label (it never blocks `/gtfs/schedule` from serving the active
 * version). An invalid value falls back to a shorter, more conservative
 * window (30 days, the Worker's previous hardcoded constant) so a broken
 * policy file fails toward reporting content stale sooner, not toward
 * silently hiding staleness, and the fallback is logged so it is visible in
 * observability rather than silent.
 */
const GTFS_STALE_AFTER_DAYS_FALLBACK = 30;

export function resolverStaleAfterDays(policy: unknown): number {
  const valor = policy !== null && typeof policy === "object"
    ? (policy as { staleAfterDays?: unknown }).staleAfterDays
    : undefined;
  if (typeof valor === "number" && Number.isFinite(valor) && valor > 0) return valor;
  console.error(JSON.stringify({
    evento: "gtfs_freshness_policy_invalida",
    staleAfterDays: valor,
    fallbackDias: GTFS_STALE_AFTER_DAYS_FALLBACK
  }));
  return GTFS_STALE_AFTER_DAYS_FALLBACK;
}

const GTFS_STALE_AFTER_DAYS = resolverStaleAfterDays(gtfsFreshnessPolicy);
const GTFS_STALE_AFTER_MS = GTFS_STALE_AFTER_DAYS * 24 * 60 * 60 * 1_000;

const GTFS_OUTCOMES = ["approved", "rejected", "unchanged", "error"] as const;
export type GtfsCheckOutcome = (typeof GTFS_OUTCOMES)[number];

const GTFS_COUNT_KEYS = ["routes", "trips", "stops", "stopTimes", "shapes"] as const;
export type GtfsCountKey = (typeof GTFS_COUNT_KEYS)[number];
export type GtfsCounts = Record<GtfsCountKey, number>;

/**
 * Public contract written to CATALOG_STORE at `gtfs:active`.
 * The R2 key is derived from sha256 and is intentionally not stored separately.
 */
export type GtfsActiveMetadata = {
  schemaVersion: typeof GTFS_SCHEMA_VERSION;
  sha256: string;
  size: number;
  sourceUrl: string;
  sourceLastModified: string | null;
  /**
   * Whether `sourceLastModified === null` is an explicit, authorized override
   * (`allow_unknown_source_date` in the publish workflow) rather than a
   * silent gap. Absent on records written before this field existed; the
   * reader backfills `sourceLastModified !== null` in that case. This never
   * drives `state` on its own — see `statusPublico` — but is kept for audit.
   */
  sourceDateKnown: boolean;
  validatedAt: string;
  approvedAt: string;
  counts: GtfsCounts;
};

/** Public contract written to CATALOG_STORE at `gtfs:last-check`. */
export type GtfsLastCheckMetadata = {
  schemaVersion: typeof GTFS_SCHEMA_VERSION;
  checkedAt: string;
  outcome: GtfsCheckOutcome;
  /**
   * The active sha256 *at the time this check ran*. `statusPublico` only
   * trusts this record for the public `state` when it equals the currently
   * active sha256 — otherwise the record describes a check that ran against
   * a since-replaced (or since-rolled-back) active version, and is exposed
   * only informationally with `consistent: false`.
   */
  activeSha256: string | null;
};

/** Public contract written to CATALOG_STORE at `gtfs:last-rejection`. */
export type GtfsLastRejectionMetadata = {
  schemaVersion: typeof GTFS_SCHEMA_VERSION;
  sha256: string | null;
  checkedAt: string;
  reasonCodes: string[];
};

export type GtfsPublicStatus = {
  schemaVersion: typeof GTFS_SCHEMA_VERSION;
  state: "fresh" | "stale" | "rejected" | "unavailable";
  /**
   * Additive (schemaVersion stays 1). The active content's own freshness
   * ("fresh"/"stale"), computed independently of any rejection correlation.
   * `null` only when there is no active version at all (`state ===
   * "unavailable"`). Exists because `state === "rejected"` is informational
   * about the last check, not about the content being served — without this
   * field a stale active version whose last check happened to be rejected
   * looked indistinguishable from a fresh one from the public contract alone.
   */
  contentState: "fresh" | "stale" | null;
  sha256: string | null;
  size: number | null;
  sourceUrl: string | null;
  sourceLastModified: string | null;
  validatedAt: string | null;
  approvedAt: string | null;
  counts: GtfsCounts | null;
  lastCheck: {
    checkedAt: string;
    outcome: GtfsCheckOutcome;
    activeSha256: string | null;
    /** True when `activeSha256` matches the currently active sha256 (see `GtfsLastCheckMetadata`). */
    consistent: boolean;
  } | null;
  lastRejectedCandidate: {
    sha256: string | null;
    checkedAt: string;
    reasonCodes: string[];
  } | null;
};

export {
  GTFS_ACTIVE_KEY,
  GTFS_LAST_CHECK_KEY,
  GTFS_LAST_REJECTION_KEY,
  GTFS_SCHEMA_VERSION,
  GTFS_STALE_AFTER_DAYS,
  GTFS_VERSION_PREFIX
};

export async function rotaGtfsSchedule(request: Request, env: Env): Promise<Response> {
  const active = await lerAtivo(env);
  if (!active) return respostaIndisponivel();

  if (!env.GTFS_BUCKET) return respostaIndisponivel();

  // O hash ativo ja esta no KV: o app que tem este arquivo recebe 304 sem
  // leitura no R2. O corpo so e aberto quando vai ser enviado.
  const etag = `"${active.sha256}"`;
  if (ifNoneMatch(request.headers.get("If-None-Match"), etag)) {
    const headers = cabecalhosArquivo(active, etag, active.size);
    headers.delete("Content-Length");
    return new Response(null, {
      status: 304,
      headers
    });
  }

  let objeto: R2ObjectBody | null;
  try {
    objeto = await env.GTFS_BUCKET.get(chaveVersao(active.sha256));
  } catch {
    console.error(JSON.stringify({ evento: "gtfs_r2_leitura_falhou" }));
    return respostaIndisponivel();
  }

  if (!objeto?.body) return respostaIndisponivel();
  if (Number.isSafeInteger(objeto.size) && objeto.size !== active.size) {
    console.error(JSON.stringify({ evento: "gtfs_r2_tamanho_inesperado" }));
    return respostaIndisponivel();
  }

  return new Response(objeto.body, {
    status: 200,
    headers: cabecalhosArquivo(active, etag, objeto.size)
  });
}

export async function rotaGtfsStatus(env: Env, agora = Date.now()): Promise<Response> {
  const [ativo, ultimaVerificacao, ultimaRejeicao] = await Promise.all([
    lerAtivo(env),
    lerUltimaVerificacao(env),
    lerUltimaRejeicao(env)
  ]);

  const status = statusPublico(ativo, ultimaVerificacao, ultimaRejeicao, agora);
  return new Response(JSON.stringify(status), {
    status: 200,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, max-age=60",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

export function chaveVersao(sha256: string): string {
  return `${GTFS_VERSION_PREFIX}${sha256}.zip`;
}

/**
 * Precise semantics (README Section 4.2):
 *
 * - `unavailable`: there is no valid `gtfs:active` pointer at all. Nothing
 *   else matters until an active version exists. `contentState` is `null`.
 * - `rejected`: informational only — it never means "nothing is being
 *   served". It is declared when the last recorded check (`gtfs:last-check`)
 *   ran *against the currently active sha256* (`consistent: true`, i.e.
 *   `lastCheck.activeSha256 === ativo.sha256`) and its outcome was
 *   `"rejected"` for a candidate that is NOT the active version itself. A
 *   `gtfs:last-check`/`gtfs:last-rejection` that describes a different,
 *   since-replaced active sha256 is stale bookkeeping and is ignored for
 *   `state` (exposed with `consistent: false` instead); a rejected candidate
 *   whose sha256 equals the active one is treated the same way, since it
 *   cannot be a real regression against itself. The app must keep receiving
 *   `/gtfs/schedule` unchanged regardless of this state. Crucially,
 *   `rejected` says nothing about whether the SERVED content is itself fresh
 *   or stale — that is `contentState`, computed independently below, so a
 *   stale active version whose last check happens to be rejected is never
 *   silently reported as if it were fine.
 * - `stale`: the active version's source date is unknown
 *   (`sourceLastModified === null`, e.g. the source omitted `Last-Modified`
 *   and promotion was explicitly overridden) OR that date is older than
 *   `GTFS_STALE_AFTER_MS`. An unknown source date is NEVER treated as fresh —
 *   it never falls back to `approvedAt`, which only reflects when this
 *   Worker happened to promote the file, not the age of its content.
 * - `fresh`: none of the above — an active version exists, its source date
 *   is known and within the staleness window, and no rejection currently
 *   correlates to it.
 *
 * `contentState` (additive, `schemaVersion` stays 1) is the same
 * fresh/stale judgment as above but computed on its own, regardless of
 * `rejected`: it is `"stale"`/`"fresh"` whenever an active version exists,
 * and `null` only when `state === "unavailable"`. `state` keeps its exact
 * prior meaning for backward compatibility — `contentState` is what lets a
 * caller tell a stale-but-rejected active version apart from a fresh one
 * without guessing from `state` alone.
 */
export function statusPublico(
  ativo: GtfsActiveMetadata | null,
  ultimaVerificacao: GtfsLastCheckMetadata | null,
  ultimaRejeicao: GtfsLastRejectionMetadata | null,
  agora = Date.now()
): GtfsPublicStatus {
  const consistente = ativo !== null && ultimaVerificacao !== null && ultimaVerificacao.activeSha256 === ativo.sha256;
  const base = {
    schemaVersion: GTFS_SCHEMA_VERSION,
    sha256: ativo?.sha256 ?? null,
    size: ativo?.size ?? null,
    sourceUrl: ativo?.sourceUrl ?? null,
    sourceLastModified: ativo?.sourceLastModified ?? null,
    validatedAt: ativo?.validatedAt ?? null,
    approvedAt: ativo?.approvedAt ?? null,
    counts: ativo?.counts ?? null,
    lastCheck: ultimaVerificacao ? {
      checkedAt: ultimaVerificacao.checkedAt,
      outcome: ultimaVerificacao.outcome,
      activeSha256: ultimaVerificacao.activeSha256,
      consistent: consistente
    } : null,
    lastRejectedCandidate: ultimaRejeicao ? {
      sha256: ultimaRejeicao.sha256,
      checkedAt: ultimaRejeicao.checkedAt,
      reasonCodes: ultimaRejeicao.reasonCodes
    } : null
  } satisfies Omit<GtfsPublicStatus, "state" | "contentState">;

  if (!ativo) return { ...base, state: "unavailable", contentState: null };

  const conteudoState = calcularEstadoConteudo(ativo, agora);

  const candidatoRejeitadoDistintoDoAtivo = ultimaRejeicao === null || ultimaRejeicao.sha256 !== ativo.sha256;
  const rejeicaoCorrelacionada = consistente &&
    ultimaVerificacao?.outcome === "rejected" &&
    candidatoRejeitadoDistintoDoAtivo;
  if (rejeicaoCorrelacionada) return { ...base, state: "rejected", contentState: conteudoState };

  return { ...base, state: conteudoState, contentState: conteudoState };
}

/** The fresh/stale judgment on its own, independent of any rejection correlation. See `statusPublico`. */
function calcularEstadoConteudo(ativo: GtfsActiveMetadata, agora: number): "fresh" | "stale" {
  if (ativo.sourceLastModified === null) return "stale";
  const aprovadoEm = Date.parse(ativo.sourceLastModified);
  const stale = !Number.isFinite(aprovadoEm) || agora - aprovadoEm > GTFS_STALE_AFTER_MS;
  return stale ? "stale" : "fresh";
}

async function lerAtivo(env: Env): Promise<GtfsActiveMetadata | null> {
  return lerMetadata(env, GTFS_ACTIVE_KEY, validarAtivo);
}

async function lerUltimaVerificacao(env: Env): Promise<GtfsLastCheckMetadata | null> {
  return lerMetadata(env, GTFS_LAST_CHECK_KEY, validarUltimaVerificacao);
}

async function lerUltimaRejeicao(env: Env): Promise<GtfsLastRejectionMetadata | null> {
  return lerMetadata(env, GTFS_LAST_REJECTION_KEY, validarUltimaRejeicao);
}

async function lerMetadata<T>(
  env: Env,
  chave: string,
  validar: (valor: unknown) => T | null
): Promise<T | null> {
  try {
    const valor = await env.CATALOG_STORE.get<unknown>(chave, "json");
    return validar(valor);
  } catch {
    console.error(JSON.stringify({ evento: "gtfs_metadata_leitura_falhou", chave }));
    return null;
  }
}

export function validarAtivo(valor: unknown): GtfsActiveMetadata | null {
  if (!objeto(valor) || valor.schemaVersion !== GTFS_SCHEMA_VERSION) return null;
  const sha256 = texto(valor.sha256).toLowerCase();
  const sourceUrl = urlPublica(valor.sourceUrl);
  const sourceLastModified = dataIsoOuNulo(valor.sourceLastModified);
  const validatedAt = dataIso(valor.validatedAt);
  const approvedAt = dataIso(valor.approvedAt);
  const size = numeroSeguro(valor.size);
  const counts = validarContagens(valor.counts);
  if (!/^[a-f0-9]{64}$/.test(sha256) || !sourceUrl || !validatedAt || !approvedAt || !counts) return null;
  if (!Number.isSafeInteger(size) || size <= 0 || size > MAX_GTFS_SIZE_BYTES) return null;
  // Backward-compatible: records written before this field existed have no
  // opinion on it, so it is derived from sourceLastModified instead of
  // rejecting the whole record.
  const sourceDateKnown = typeof valor.sourceDateKnown === "boolean"
    ? valor.sourceDateKnown
    : sourceLastModified !== null;
  return {
    schemaVersion: GTFS_SCHEMA_VERSION,
    sha256,
    size,
    sourceUrl,
    sourceLastModified,
    sourceDateKnown,
    validatedAt,
    approvedAt,
    counts
  };
}

export function validarUltimaVerificacao(valor: unknown): GtfsLastCheckMetadata | null {
  if (!objeto(valor) || valor.schemaVersion !== GTFS_SCHEMA_VERSION) return null;
  const checkedAt = dataIso(valor.checkedAt);
  const outcome = texto(valor.outcome) as GtfsCheckOutcome;
  const activeSha256 = shaOuNulo(valor.activeSha256);
  if (!checkedAt || !GTFS_OUTCOMES.includes(outcome) || (valor.activeSha256 !== null && !activeSha256)) return null;
  return { schemaVersion: GTFS_SCHEMA_VERSION, checkedAt, outcome, activeSha256 };
}

export function validarUltimaRejeicao(valor: unknown): GtfsLastRejectionMetadata | null {
  if (!objeto(valor) || valor.schemaVersion !== GTFS_SCHEMA_VERSION) return null;
  const checkedAt = dataIso(valor.checkedAt);
  const sha256 = shaOuNulo(valor.sha256);
  const reasonCodes = Array.isArray(valor.reasonCodes)
    ? valor.reasonCodes.filter((item): item is string => typeof item === "string" && /^[A-Z0-9_]{1,64}$/.test(item)).slice(0, 20)
    : [];
  if (!checkedAt || (valor.sha256 !== null && !sha256) || reasonCodes.length === 0) return null;
  return { schemaVersion: GTFS_SCHEMA_VERSION, sha256, checkedAt, reasonCodes };
}

function validarContagens(valor: unknown): GtfsCounts | null {
  if (!objeto(valor)) return null;
  const contagens = {} as GtfsCounts;
  for (const chave of GTFS_COUNT_KEYS) {
    const numero = numeroSeguro(valor[chave]);
    if (!Number.isSafeInteger(numero) || numero < 0) return null;
    contagens[chave] = numero;
  }
  return contagens;
}

function cabecalhosArquivo(ativo: GtfsActiveMetadata, etag: string, tamanho: number): Headers {
  const ultimoModificado = Date.parse(ativo.sourceLastModified ?? ativo.approvedAt);
  const headers = new Headers({
    "Content-Type": "application/zip",
    "Content-Disposition": "attachment; filename=\"gtfs.zip\"",
    "Cache-Control": "public, max-age=300, stale-while-revalidate=86400",
    ETag: etag,
    "Last-Modified": new Date(ultimoModificado).toUTCString(),
    "X-Content-Type-Options": "nosniff"
  });
  if (Number.isSafeInteger(tamanho) && tamanho >= 0) headers.set("Content-Length", String(tamanho));
  return headers;
}

function ifNoneMatch(valor: string | null, etag: string): boolean {
  if (!valor) return false;
  return valor.split(",").some((candidato) => {
    const item = candidato.trim();
    return item === "*" || item === etag || item === `W/${etag}`;
  });
}

function respostaIndisponivel(): Response {
  return new Response(JSON.stringify({ schemaVersion: GTFS_SCHEMA_VERSION, state: "unavailable", erro: "GTFS indisponivel" }), {
    status: 503,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "Retry-After": "300",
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

function shaOuNulo(valor: unknown): string | null {
  if (valor === null) return null;
  const sha = texto(valor).toLowerCase();
  return /^[a-f0-9]{64}$/.test(sha) ? sha : null;
}

function dataIso(valor: unknown): string | null {
  const data = texto(valor);
  if (!data || !Number.isFinite(Date.parse(data))) return null;
  return new Date(data).toISOString();
}

function dataIsoOuNulo(valor: unknown): string | null {
  return valor === null ? null : dataIso(valor);
}

function urlPublica(valor: unknown): string | null {
  const textoUrl = texto(valor);
  try {
    const url = new URL(textoUrl);
    if (url.protocol !== "https:" || url.username || url.password) return null;
    return `${url.origin}${url.pathname}`;
  } catch {
    return null;
  }
}
