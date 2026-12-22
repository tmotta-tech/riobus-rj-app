import { describe, expect, it } from "vitest";
import {
  assertCertificateMatches,
  assertVersionCodeIncreases,
  buildAppManifest,
  parseAaptBadging,
  parseApksignerCertificateDigests,
  sanitizeReleaseNotes
} from "../scripts/app-release.mjs";

const sha256 = "a".repeat(64);

const validInput = () => ({
  versionCode: 7,
  versionName: "1.5.0",
  sha256,
  size: 12345678,
  minSdk: 24,
  publishedAt: "2026-09-22T12:00:00Z",
  notes: "Correções de estabilidade."
});

describe("buildAppManifest", () => {
  it("builds a manifest matching the Worker's app:latest contract", () => {
    expect(buildAppManifest(validInput())).toEqual({
      schemaVersion: 1,
      versionCode: 7,
      versionName: "1.5.0",
      sha256,
      size: 12345678,
      minSdk: 24,
      publishedAt: "2026-09-22T12:00:00.000Z",
      notes: "Correções de estabilidade."
    });
  });

  it("normalizes sha256 to lowercase", () => {
    expect(buildAppManifest({ ...validInput(), sha256: sha256.toUpperCase() }).sha256).toBe(sha256);
  });

  it("defaults notes to null when absent or blank", () => {
    expect(buildAppManifest({ ...validInput(), notes: null }).notes).toBeNull();
    expect(buildAppManifest({ ...validInput(), notes: "   " }).notes).toBeNull();
    const { notes, ...rest } = validInput();
    expect(buildAppManifest(rest).notes).toBeNull();
  });

  it("rejects a non-positive or fractional versionCode", () => {
    expect(() => buildAppManifest({ ...validInput(), versionCode: 0 })).toThrow(/versionCode/);
    expect(() => buildAppManifest({ ...validInput(), versionCode: -1 })).toThrow(/versionCode/);
    expect(() => buildAppManifest({ ...validInput(), versionCode: 1.5 })).toThrow(/versionCode/);
  });

  it("rejects an empty or too-long versionName", () => {
    expect(() => buildAppManifest({ ...validInput(), versionName: "" })).toThrow(/versionName/);
    expect(() => buildAppManifest({ ...validInput(), versionName: "x".repeat(33) })).toThrow(/versionName/);
  });

  it("rejects an invalid sha256", () => {
    expect(() => buildAppManifest({ ...validInput(), sha256: "nao-hash" })).toThrow(/sha256/);
  });

  it("rejects a non-positive size or one above 150 MiB", () => {
    expect(() => buildAppManifest({ ...validInput(), size: 0 })).toThrow(/size/);
    expect(() => buildAppManifest({ ...validInput(), size: 150 * 1024 * 1024 + 1 })).toThrow(/size/);
  });

  it("rejects a non-positive minSdk", () => {
    expect(() => buildAppManifest({ ...validInput(), minSdk: 0 })).toThrow(/minSdk/);
  });

  it("rejects an invalid publishedAt", () => {
    expect(() => buildAppManifest({ ...validInput(), publishedAt: "not-a-date" })).toThrow(/publishedAt/);
  });
});

describe("sanitizeReleaseNotes", () => {
  it("passes through a short note trimmed", () => {
    expect(sanitizeReleaseNotes("  Correções de bug.  ")).toBe("Correções de bug.");
  });

  it("returns null for empty, blank or absent input", () => {
    expect(sanitizeReleaseNotes(null)).toBeNull();
    expect(sanitizeReleaseNotes(undefined)).toBeNull();
    expect(sanitizeReleaseNotes("   ")).toBeNull();
  });

  it("truncates instead of rejecting a note over 500 characters", () => {
    const longa = "x".repeat(600);
    const resultado = sanitizeReleaseNotes(longa);
    expect(resultado).toHaveLength(500);
    expect(resultado).toBe("x".repeat(500));
  });
});

describe("assertVersionCodeIncreases", () => {
  it("accepts any positive versionCode when there is no current pointer", () => {
    expect(assertVersionCodeIncreases(1, "")).toBe(1);
    expect(assertVersionCodeIncreases(7, null)).toBe(7);
    expect(assertVersionCodeIncreases(7, undefined)).toBe(7);
  });

  it("accepts a strictly greater versionCode", () => {
    expect(assertVersionCodeIncreases(8, 7)).toBe(8);
  });

  it("refuses an equal or lower versionCode (never lets a publish reuse or regress it)", () => {
    expect(() => assertVersionCodeIncreases(7, 7)).toThrow(/does not strictly increase/);
    expect(() => assertVersionCodeIncreases(6, 7)).toThrow(/does not strictly increase/);
  });
});

describe("parseAaptBadging", () => {
  const badging = () => [
    "package: name='rj.gov.riobus' versionCode='7' versionName='1.5.0' compileSdkVersion='34'",
    "sdkVersion:'24'",
    "targetSdkVersion:'34'",
    "uses-permission: name='android.permission.INTERNET'"
  ].join("\n");

  it("extracts versionCode, versionName and minSdk", () => {
    expect(parseAaptBadging(badging())).toEqual({ versionCode: 7, versionName: "1.5.0", minSdk: 24 });
  });

  it("accepts minSdkVersion emitted by aapt2 36.x", () => {
    expect(parseAaptBadging(badging().replace("sdkVersion:'24'", "minSdkVersion:'24'")))
      .toEqual({ versionCode: 7, versionName: "1.5.0", minSdk: 24 });
  });

  it("rejects conflicting minimum SDK declarations", () => {
    expect(() => parseAaptBadging(`${badging()}\nminSdkVersion:'25'`)).toThrow(/conflicting minSdk/);
  });

  it("fails on empty input", () => {
    expect(() => parseAaptBadging("")).toThrow(/empty/);
  });

  it("fails when versionCode, versionName or sdkVersion are missing", () => {
    expect(() => parseAaptBadging("package: name='x'\nsdkVersion:'24'")).toThrow(/versionCode/);
    expect(() => parseAaptBadging("package: name='x' versionCode='7'\nsdkVersion:'24'")).toThrow(/versionName/);
    expect(() => parseAaptBadging("package: name='x' versionCode='7' versionName='1.0'")).toThrow(/sdkVersion/);
  });
});

describe("parseApksignerCertificateDigests / assertCertificateMatches", () => {
  const digest = "b".repeat(64);
  const apksignerOutput = () => [
    "Verifies",
    "Verified using v2 scheme (APK Signature Scheme v2): true",
    "Signer #1 certificate DN: CN=RioBus",
    `Signer #1 certificate SHA-256 digest: ${digest}`,
    "Signer #1 certificate SHA-1 digest: cccccccccccccccccccccccccccccccccccccc"
  ].join("\n");

  it("extracts every signer SHA-256 digest, lowercased", () => {
    expect(parseApksignerCertificateDigests(apksignerOutput())).toEqual([digest]);
    expect(parseApksignerCertificateDigests(apksignerOutput().replace(digest, digest.toUpperCase())))
      .toEqual([digest]);
  });

  it("also parses a colon-separated digest form", () => {
    const comColons = digest.match(/../g).join(":");
    expect(parseApksignerCertificateDigests(`Signer #1 certificate SHA-256 digest: ${comColons}`)).toEqual([digest]);
  });

  it("fails when there is no SHA-256 digest line", () => {
    expect(() => parseApksignerCertificateDigests("Verifies")).toThrow(/SHA-256/);
  });

  it("matches the expected certificate and returns it normalized", () => {
    expect(assertCertificateMatches(apksignerOutput(), digest.toUpperCase())).toBe(digest);
  });

  it("fails when the expected sha256 is missing or malformed", () => {
    expect(() => assertCertificateMatches(apksignerOutput(), "")).toThrow(/RIOBUS_RELEASE_CERT_SHA256/);
    expect(() => assertCertificateMatches(apksignerOutput(), "nao-hash")).toThrow(/RIOBUS_RELEASE_CERT_SHA256/);
  });

  it("fails when no signer digest matches the expected certificate", () => {
    expect(() => assertCertificateMatches(apksignerOutput(), "c".repeat(64))).toThrow(/does not match/);
  });
});
