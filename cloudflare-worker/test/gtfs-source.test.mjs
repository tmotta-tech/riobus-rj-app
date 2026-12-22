import { describe, expect, it } from "vitest";
import {
  ALLOWED_SOURCE_HOSTS,
  isAllowedSourceHost,
  normalizeSha256,
  parseMirrors,
  pickNewestSource,
  probeSource,
  resolveEffectiveSource,
  validateSourceUrl
} from "../scripts/gtfs-source.mjs";

const DEFAULT_URL = "https://dados.mobilidade.rio/gtfs/schedule";
const AUGUST_URL = "https://files.mobilitydatabase.org/mdb-1791/mdb-1791-202608080056/mdb-1791-202608080056.zip";
const AUGUST_SHA256 = "c3656db1f22a81f2571b72105d96a219190ae5c5e426ae76eda35e896caa3176";

describe("ALLOWED_SOURCE_HOSTS", () => {
  it("is exactly the two documented hosts", () => {
    expect(ALLOWED_SOURCE_HOSTS).toEqual(["dados.mobilidade.rio", "files.mobilitydatabase.org"]);
  });
});

describe("isAllowedSourceHost", () => {
  it("allows the exact allowlisted hosts", () => {
    expect(isAllowedSourceHost("dados.mobilidade.rio")).toBe(true);
    expect(isAllowedSourceHost("files.mobilitydatabase.org")).toBe(true);
  });

  it("rejects a subdomain lookalike that appends attacker-controlled labels", () => {
    expect(isAllowedSourceHost("dados.mobilidade.rio.evil.com")).toBe(false);
  });

  it("rejects a lookalike that merely contains the allowed name as a substring", () => {
    expect(isAllowedSourceHost("evil-dados.mobilidade.rio")).toBe(false);
  });

  it("rejects an unrelated host", () => {
    expect(isAllowedSourceHost("example.com")).toBe(false);
  });

  it("rejects non-string input", () => {
    expect(isAllowedSourceHost(undefined)).toBe(false);
    expect(isAllowedSourceHost(null)).toBe(false);
  });
});

describe("normalizeSha256", () => {
  it("lowercases a valid uppercase sha256", () => {
    expect(normalizeSha256(AUGUST_SHA256.toUpperCase())).toBe(AUGUST_SHA256);
  });

  it("accepts an already-lowercase sha256 unchanged", () => {
    expect(normalizeSha256(AUGUST_SHA256)).toBe(AUGUST_SHA256);
  });

  it("trims surrounding whitespace", () => {
    expect(normalizeSha256(`  ${AUGUST_SHA256}  `)).toBe(AUGUST_SHA256);
  });

  it("rejects a short value", () => {
    expect(normalizeSha256("abc123")).toBeNull();
  });

  it("rejects non-hex characters", () => {
    expect(normalizeSha256("g".repeat(64))).toBeNull();
  });

  it("rejects empty, missing, and non-string input", () => {
    expect(normalizeSha256("")).toBeNull();
    expect(normalizeSha256(undefined)).toBeNull();
    expect(normalizeSha256(null)).toBeNull();
    expect(normalizeSha256(123)).toBeNull();
  });
});

describe("validateSourceUrl", () => {
  it("accepts the default dados.mobilidade.rio URL", () => {
    const result = validateSourceUrl(DEFAULT_URL);
    expect(result).toEqual({ ok: true, url: DEFAULT_URL });
  });

  it("accepts a files.mobilitydatabase.org snapshot URL", () => {
    const result = validateSourceUrl(AUGUST_URL);
    expect(result).toEqual({ ok: true, url: AUGUST_URL });
  });

  it("strips a URL fragment from the canonicalized result", () => {
    const result = validateSourceUrl(`${DEFAULT_URL}#ignored`);
    expect(result).toEqual({ ok: true, url: DEFAULT_URL });
  });

  it("rejects http (non-HTTPS)", () => {
    const result = validateSourceUrl("http://dados.mobilidade.rio/gtfs/schedule");
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/https/i);
  });

  it("rejects a URL with embedded userinfo credentials", () => {
    const result = validateSourceUrl("https://user:pass@dados.mobilidade.rio/gtfs/schedule");
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/credentials|userinfo/i);
  });

  it("rejects a lookalike host (subdomain of an attacker-controlled domain)", () => {
    const result = validateSourceUrl("https://dados.mobilidade.rio.evil.com/gtfs/schedule");
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/not allowlisted/i);
  });

  it("rejects a lookalike host (unrelated label containing the allowed name)", () => {
    const result = validateSourceUrl("https://evil-dados.mobilidade.rio/gtfs/schedule");
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/not allowlisted/i);
  });

  it("rejects an unrelated allowlisted-looking host", () => {
    const result = validateSourceUrl("https://files.mobilitydatabase.org.attacker.net/x.zip");
    expect(result.ok).toBe(false);
  });

  it("rejects a malformed URL", () => {
    const result = validateSourceUrl("not a url");
    expect(result.ok).toBe(false);
  });

  it("rejects empty/missing input", () => {
    expect(validateSourceUrl("").ok).toBe(false);
    expect(validateSourceUrl(undefined).ok).toBe(false);
    expect(validateSourceUrl(null).ok).toBe(false);
  });
});

describe("resolveEffectiveSource", () => {
  it("uses the default URL and never requires a sha256 pin when source_url is empty (scheduled runs)", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: "",
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: ""
    });
    expect(result).toEqual({
      ok: true,
      url: DEFAULT_URL,
      isDefault: true,
      expectedSha256: null,
      requiresShaCheck: false
    });
  });

  it("uses the default URL when source_url is missing entirely (schedule trigger has no inputs context)", () => {
    const result = resolveEffectiveSource({ sourceUrlDefault: DEFAULT_URL });
    expect(result.ok).toBe(true);
    expect(result.isDefault).toBe(true);
    expect(result.requiresShaCheck).toBe(false);
  });

  it("uses the default URL when source_url is only whitespace", () => {
    const result = resolveEffectiveSource({ sourceUrlInput: "   ", sourceUrlDefault: DEFAULT_URL });
    expect(result.isDefault).toBe(true);
  });

  it("accepts an allowlisted override with a matching sha256 pin (the August seed)", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: AUGUST_URL,
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: AUGUST_SHA256.toUpperCase()
    });
    expect(result).toEqual({
      ok: true,
      url: AUGUST_URL,
      isDefault: false,
      expectedSha256: AUGUST_SHA256,
      requiresShaCheck: true
    });
  });

  it("rejects a non-default source_url with a missing expected_sha256", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: AUGUST_URL,
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: ""
    });
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/expected_sha256/);
  });

  it("rejects a non-default source_url with an invalid expected_sha256", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: AUGUST_URL,
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: "not-a-hash"
    });
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/expected_sha256/);
  });

  it("rejects a non-allowlisted source_url override even with a well-formed sha256", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: "https://example.com/gtfs.zip",
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: AUGUST_SHA256
    });
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/not allowlisted/i);
  });

  it("rejects a lookalike-host source_url override even with a well-formed sha256", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: "https://evil-dados.mobilidade.rio/gtfs/schedule",
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: AUGUST_SHA256
    });
    expect(result.ok).toBe(false);
  });

  it("rejects a non-HTTPS source_url override", () => {
    const result = resolveEffectiveSource({
      sourceUrlInput: "http://dados.mobilidade.rio/gtfs/schedule",
      sourceUrlDefault: DEFAULT_URL,
      expectedSha256Input: AUGUST_SHA256
    });
    expect(result.ok).toBe(false);
  });

  it("fails closed if even the default URL is somehow invalid", () => {
    const result = resolveEffectiveSource({ sourceUrlInput: "", sourceUrlDefault: "not a url" });
    expect(result.ok).toBe(false);
    expect(result.reason).toMatch(/default source URL is invalid/);
  });
});

describe("fonte mais nova entre padrao e espelhos (25/09/2026)", () => {
  const OFICIAL = "https://dados.mobilidade.rio/gtfs/schedule";
  const ESPELHO = "https://files.mobilitydatabase.org/mdb-1791/latest.zip";

  it("prefere o espelho quando ele e mais novo (oficial em junho, espelho em agosto)", () => {
    const escolhida = pickNewestSource([
      { url: OFICIAL, ok: true, lastModified: "Wed, 10 Jun 2026 17:51:42 GMT" },
      { url: ESPELHO, ok: true, lastModified: "Sat, 08 Aug 2026 00:56:51 GMT" }
    ]);
    expect(escolhida.url).toBe(ESPELHO);
  });

  it("mantem o padrao no empate ou sem data", () => {
    const mesmaData = "Sat, 08 Aug 2026 00:56:51 GMT";
    expect(pickNewestSource([
      { url: OFICIAL, ok: true, lastModified: mesmaData },
      { url: ESPELHO, ok: true, lastModified: mesmaData }
    ]).url).toBe(OFICIAL);
    expect(pickNewestSource([
      { url: OFICIAL, ok: true, lastModified: null },
      { url: ESPELHO, ok: true, lastModified: null }
    ]).url).toBe(OFICIAL);
  });

  it("usa o espelho quando o padrao esta fora do ar, e o padrao quando nada responde", () => {
    expect(pickNewestSource([
      { url: OFICIAL, ok: false, lastModified: null },
      { url: ESPELHO, ok: true, lastModified: null }
    ]).url).toBe(ESPELHO);
    expect(pickNewestSource([
      { url: OFICIAL, ok: false, lastModified: null },
      { url: ESPELHO, ok: false, lastModified: null }
    ]).url).toBe(OFICIAL);
  });

  it("ignora espelho mais novo que nao respondeu", () => {
    expect(pickNewestSource([
      { url: OFICIAL, ok: true, lastModified: "Wed, 10 Jun 2026 17:51:42 GMT" },
      { url: ESPELHO, ok: false, lastModified: "Sat, 08 Aug 2026 00:56:51 GMT" }
    ]).url).toBe(OFICIAL);
  });

  it("recusa espelho fora da allowlist ou sem https", () => {
    expect(parseMirrors(ESPELHO)).toEqual({ ok: true, urls: [ESPELHO] });
    expect(parseMirrors("")).toEqual({ ok: true, urls: [] });
    expect(parseMirrors("https://evil.example/gtfs.zip").ok).toBe(false);
    expect(parseMirrors("http://files.mobilitydatabase.org/x.zip").ok).toBe(false);
  });

  it("le so os cabecalhos e nunca lanca", async () => {
    let cancelado = false;
    const fetchImpl = async () => ({
      ok: true, status: 200,
      headers: new Headers({ "last-modified": "Sat, 08 Aug 2026 00:56:51 GMT" }),
      body: { cancel: async () => { cancelado = true; } }
    });
    expect(await probeSource(ESPELHO, { fetchImpl })).toMatchObject({ ok: true, lastModified: "Sat, 08 Aug 2026 00:56:51 GMT" });
    expect(cancelado).toBe(true);
    const falha = await probeSource(ESPELHO, { fetchImpl: async () => { throw new Error("rede"); } });
    expect(falha).toMatchObject({ ok: false, error: "rede" });
  });
});
