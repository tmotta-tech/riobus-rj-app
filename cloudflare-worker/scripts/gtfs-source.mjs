#!/usr/bin/env node

/**
 * Resolves and validates the GTFS source URL used by `.github/workflows/gtfs.yml`
 * for a given run: either the workflow's default (scheduled runs, and
 * `workflow_dispatch` with an empty `source_url` input) or an explicit
 * `workflow_dispatch` override, which must be allowlisted and pinned to a
 * known sha256 before anything downloads it.
 *
 * This module has no project or Cloudflare dependencies and performs no I/O
 * of its own (no network, no filesystem beyond the tiny CLI wrapper below),
 * so it can be unit tested directly and reused by any future caller.
 *
 * Security note (script injection): the workflow passes `${{ inputs.* }}`
 * into this script's environment via a step `env:` block, never by
 * interpolating the expression directly into `run:` shell text. This module
 * only ever reads those values through `process.env` / function arguments -
 * it never re-embeds them into a shell command - so a `source_url` or
 * `expected_sha256` value chosen by whoever triggers `workflow_dispatch`
 * cannot break out of a string and execute arbitrary shell code.
 *
 * CLI usage:
 *
 *   node scripts/gtfs-source.mjs resolve --github-output "$GITHUB_OUTPUT"
 *     env: GTFS_SOURCE_URL_INPUT (workflow_dispatch `source_url`, may be
 *          empty/unset - empty means "use the default"),
 *          GTFS_SOURCE_URL_DEFAULT (the workflow's own default source URL),
 *          GTFS_EXPECTED_SHA256_INPUT (workflow_dispatch `expected_sha256`,
 *          may be empty/unset)
 *          GTFS_SOURCE_URL_MIRRORS (optional, comma-separated): other
 *          trusted, allowlisted URLs that publish the same feed. Only when
 *          no explicit `source_url` was given, the default and each mirror
 *          are probed (GET headers only, body discarded) and the one with
 *          the newest `Last-Modified` wins - ties and unknown dates keep the
 *          default. Added on 2026-09-25: the official endpoint kept serving
 *          the June feed while the Mobility Database already had August, so
 *          every scheduled run re-rejected June instead of checking August.
 *
 * On success, writes `source_url`, `expected_sha256` (empty string when the
 * default URL is used and no pin was required), `requires_sha_check`
 * (`true`/`false`) and `is_default` (`true`/`false`) to the GitHub Actions
 * output file (or stdout as JSON when `--github-output` is omitted). Exits 1
 * with `::error::` on any validation failure - the caller runs under
 * `set -euo pipefail`, so this fails the job before any download starts
 * (fail-closed): an unrecognized host, non-HTTPS scheme, embedded
 * credentials, or a non-default URL missing its required sha256 pin all stop
 * the workflow here, before the first byte is fetched.
 */

import { appendFile, writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

/**
 * Exactly these two hosts, matched by exact (case-insensitive, per the
 * WHATWG URL spec which already lowercases `URL#hostname`) equality - never
 * substring/suffix/prefix matching. Exact equality is what defeats lookalike
 * hosts such as `dados.mobilidade.rio.evil.com` (a subdomain of `evil.com`)
 * or `evil-dados.mobilidade.rio` (an unrelated label that merely contains the
 * allowed name as a substring): neither string equals either entry below.
 */
export const ALLOWED_SOURCE_HOSTS = Object.freeze([
  "dados.mobilidade.rio",
  "files.mobilitydatabase.org"
]);

const SHA256_PATTERN = /^[0-9a-f]{64}$/;

export function isAllowedSourceHost(hostname) {
  return typeof hostname === "string" && ALLOWED_SOURCE_HOSTS.includes(hostname);
}

/**
 * Normalizes a candidate sha256 string to lowercase hex. Returns `null` for
 * anything that is not exactly 64 hex characters once trimmed - including an
 * empty/missing value - never throws. Uppercase (and mixed-case) input is
 * accepted and normalized rather than rejected, matching how sha256 values
 * are already normalized elsewhere in this codebase (`gtfs-state.mjs`,
 * `src/gtfs.ts`: `.toLowerCase()` before the `^[a-f0-9]{64}$` check).
 */
export function normalizeSha256(value) {
  if (typeof value !== "string") return null;
  const trimmed = value.trim().toLowerCase();
  return SHA256_PATTERN.test(trimmed) ? trimmed : null;
}

/**
 * Validates a candidate source URL against the allowlist: HTTPS only, no
 * embedded userinfo (`user:pass@host`), and an exact-match host. Returns
 * `{ ok: true, url }` with `url` canonicalized to `origin + pathname +
 * search` (fragment stripped, nothing else changed) or `{ ok: false, reason
 * }`. Never throws.
 */
export function validateSourceUrl(rawUrl) {
  if (typeof rawUrl !== "string" || rawUrl.trim() === "") {
    return { ok: false, reason: "source URL is empty" };
  }
  let url;
  try {
    url = new URL(rawUrl.trim());
  } catch {
    return { ok: false, reason: `source URL is not a valid absolute URL: ${rawUrl}` };
  }
  if (url.protocol !== "https:") {
    return { ok: false, reason: `source URL must use https, got: ${url.protocol}` };
  }
  if (url.username || url.password) {
    return { ok: false, reason: "source URL must not contain embedded credentials (userinfo)" };
  }
  if (!isAllowedSourceHost(url.hostname)) {
    return {
      ok: false,
      reason: `source URL host is not allowlisted: ${url.hostname} (allowed: ${ALLOWED_SOURCE_HOSTS.join(", ")})`
    };
  }
  return { ok: true, url: `${url.origin}${url.pathname}${url.search}` };
}

/**
 * Resolves the effective source URL and required sha256 pin for a single
 * workflow run.
 *
 * - `sourceUrlInput` empty/missing (scheduled runs always land here, and so
 *   does `workflow_dispatch` when the operator leaves `source_url` at its
 *   documented default of an empty string) uses `sourceUrlDefault` and never
 *   requires a sha256 pin - the default URL is the one the workflow already
 *   trusts day to day.
 * - `sourceUrlInput` non-empty is a `workflow_dispatch` override: it must
 *   pass `validateSourceUrl` AND `expectedSha256Input` must normalize to a
 *   valid sha256, or the whole resolution fails closed. This is what makes
 *   an ad hoc seed (e.g. the August snapshot at
 *   files.mobilitydatabase.org) both allowlisted and pinned, never an
 *   unpinned arbitrary download.
 */
export function resolveEffectiveSource({ sourceUrlInput, sourceUrlDefault, expectedSha256Input } = {}) {
  const trimmedInput = typeof sourceUrlInput === "string" ? sourceUrlInput.trim() : "";
  const isDefault = trimmedInput === "";

  const candidateUrl = isDefault ? sourceUrlDefault : trimmedInput;
  const validated = validateSourceUrl(candidateUrl);
  if (!validated.ok) {
    return { ok: false, reason: isDefault ? `default source URL is invalid: ${validated.reason}` : validated.reason };
  }

  if (isDefault) {
    return { ok: true, url: validated.url, isDefault: true, expectedSha256: null, requiresShaCheck: false };
  }

  const sha256 = normalizeSha256(expectedSha256Input);
  if (!sha256) {
    return {
      ok: false,
      reason: "expected_sha256 is required (64 lowercase-or-uppercase hex characters) when source_url differs from the default"
    };
  }
  return { ok: true, url: validated.url, isDefault: false, expectedSha256: sha256, requiresShaCheck: true };
}

/**
 * Chooses among probed sources: `probes` is `[{ url, ok, lastModified }]`
 * with the default first. The newest parsable `lastModified` among the
 * reachable ones wins; a tie, or no date at all, keeps the earliest entry
 * (the default). An unreachable default yields to a reachable mirror. When
 * nothing is reachable the default is returned, so the download step fails
 * with its own, more specific error. Pure; never throws.
 */
export function pickNewestSource(probes) {
  const lista = Array.isArray(probes) ? probes.filter((probe) => probe && typeof probe.url === "string") : [];
  if (lista.length === 0) return null;
  const alcancaveis = lista.filter((probe) => probe.ok);
  if (alcancaveis.length === 0) return lista[0];
  let escolhida = alcancaveis[0];
  let escolhidaMs = Date.parse(escolhida.lastModified ?? "");
  for (const probe of alcancaveis.slice(1)) {
    const ms = Date.parse(probe.lastModified ?? "");
    if (Number.isFinite(ms) && (!Number.isFinite(escolhidaMs) || ms > escolhidaMs)) {
      escolhida = probe;
      escolhidaMs = ms;
    }
  }
  return escolhida;
}

/**
 * Reads only the response headers of a GET (the official endpoint answers
 * HEAD with 404) and cancels the body. Never throws.
 */
export async function probeSource(url, { fetchImpl = fetch, timeoutMs = 30_000 } = {}) {
  try {
    const response = await fetchImpl(url, {
      method: "GET",
      redirect: "follow",
      signal: AbortSignal.timeout(timeoutMs),
      headers: { accept: "application/zip, application/octet-stream" }
    });
    const lastModified = response.headers.get("last-modified");
    await response.body?.cancel?.().catch?.(() => undefined);
    return { url, ok: response.ok, status: response.status, lastModified };
  } catch (error) {
    return { url, ok: false, status: null, lastModified: null, error: error instanceof Error ? error.message : String(error) };
  }
}

/**
 * Parses GTFS_SOURCE_URL_MIRRORS. Every entry must pass `validateSourceUrl`;
 * an invalid one fails closed (it is workflow configuration, not input).
 */
export function parseMirrors(raw) {
  const itens = typeof raw === "string" ? raw.split(",").map((item) => item.trim()).filter(Boolean) : [];
  const urls = [];
  for (const item of itens) {
    const validated = validateSourceUrl(item);
    if (!validated.ok) return { ok: false, reason: `mirror URL is invalid: ${validated.reason}` };
    urls.push(validated.url);
  }
  return { ok: true, urls };
}

function githubOutputLines(result) {
  return [
    `source_url=${result.url}`,
    `expected_sha256=${result.expectedSha256 ?? ""}`,
    `requires_sha_check=${result.requiresShaCheck ? "true" : "false"}`,
    `is_default=${result.isDefault ? "true" : "false"}`
  ];
}

function parseArgs(argv) {
  if (argv.length === 0) throw new Error("a subcommand is required: resolve");
  const [kind, ...rest] = argv;
  if (kind !== "resolve") throw new Error(`unknown subcommand: ${kind}`);
  const values = {};
  for (let index = 0; index < rest.length; index++) {
    const arg = rest[index];
    if (!arg.startsWith("--")) throw new Error(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    if (!["github-output", "output"].includes(key)) throw new Error(`unknown option: --${key}`);
    const value = rest[++index];
    if (!value || value.startsWith("--")) throw new Error(`missing value for --${key}`);
    values[key] = value;
  }
  return { kind, ...values };
}

async function runCli(argv) {
  const args = parseArgs(argv);
  let result = resolveEffectiveSource({
    sourceUrlInput: process.env.GTFS_SOURCE_URL_INPUT,
    sourceUrlDefault: process.env.GTFS_SOURCE_URL_DEFAULT,
    expectedSha256Input: process.env.GTFS_EXPECTED_SHA256_INPUT
  });

  if (!result.ok) {
    console.error(`::error::gtfs-source: ${result.reason}`);
    return 1;
  }

  if (result.isDefault) {
    const mirrors = parseMirrors(process.env.GTFS_SOURCE_URL_MIRRORS);
    if (!mirrors.ok) {
      console.error(`::error::gtfs-source: ${mirrors.reason}`);
      return 1;
    }
    if (mirrors.urls.length > 0) {
      const probes = await Promise.all([result.url, ...mirrors.urls].map((url) => probeSource(url)));
      for (const probe of probes) {
        console.log(`gtfs-source: ${probe.url} -> ${probe.ok ? `HTTP ${probe.status}` : `falhou (${probe.error ?? `HTTP ${probe.status}`})`}, Last-Modified: ${probe.lastModified ?? "?"}`);
      }
      const escolhida = pickNewestSource(probes);
      if (escolhida && escolhida.url !== result.url) {
        console.log(`::notice::GTFS: usando ${escolhida.url} (mais novo que a fonte padrao)`);
        // Mirror escolhido pelo proprio workflow, nao por quem aciona o
        // dispatch: nao exige sha pinado. A promocao rebaixa a mesma URL e
        // exige o mesmo sha validado, entao uma troca no meio falha fechado.
        result = { ...result, url: escolhida.url, isDefault: false };
      }
    }
  }

  if (args["github-output"]) {
    await appendFile(resolve(args["github-output"]), `${githubOutputLines(result).join("\n")}\n`);
  } else if (args.output) {
    await writeFile(resolve(args.output), `${JSON.stringify(result, null, 2)}\n`, "utf8");
  } else {
    process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
  }
  return 0;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(`gtfs-source: ${error instanceof Error ? error.message : String(error)}`);
    process.exitCode = 2;
  }
}
