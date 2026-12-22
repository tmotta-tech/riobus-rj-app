import { describe, expect, it } from "vitest";
import {
  collectReasonCodes,
  computeOutcome,
  MAX_REASON_CODES,
  normalizeReasonCode,
  OUTCOMES,
  REASON_CODE_PATTERN
} from "../scripts/gtfs-outcome.mjs";

const SUCCESS = {
  downloadOutcome: "success",
  verifyOutcome: "success",
  auditOutcome: "success",
  auditCountsOutcome: "success",
  validatorDownloadOutcome: "success",
  validatorRunOutcome: "success",
  validatorPolicyOutcome: "success"
};

describe("contrato de outputs do job validate (Bloqueio 4)", () => {
  it("normalizes issue codes into the ^[A-Z0-9_]{1,64}$ reason-code shape", () => {
    expect(normalizeReasonCode("invalid_zip")).toBe("INVALID_ZIP");
    expect(normalizeReasonCode("zip_expansion_limit")).toBe("ZIP_EXPANSION_LIMIT");
    expect(normalizeReasonCode("route-coverage:below-min")).toBe("ROUTE_COVERAGE_BELOW_MIN");
    expect(REASON_CODE_PATTERN.test(normalizeReasonCode("route-coverage:below-min"))).toBe(true);
  });

  it("collects, dedupes and caps reason codes at 20 entries", () => {
    const auditReport = { blockingIssues: Array.from({ length: 15 }, (_, i) => ({ code: `audit_code_${i}` })) };
    const validatorPolicyResult = { blockingIssues: Array.from({ length: 15 }, (_, i) => ({ code: `validator_code_${i}` })) };
    const codes = collectReasonCodes({ auditReport, validatorPolicyResult });
    expect(codes.length).toBe(MAX_REASON_CODES);
    expect(new Set(codes).size).toBe(codes.length);
    expect(codes.every((code) => REASON_CODE_PATTERN.test(code))).toBe(true);

    const dupeReport = { blockingIssues: [{ code: "same_code" }, { code: "SAME_CODE" }, { code: "same-code" }] };
    expect(collectReasonCodes({ auditReport: dupeReport })).toEqual(["SAME_CODE"]);
  });

  it("returns approved with an empty reason_codes array when every gate passes and the sha changed", () => {
    const result = computeOutcome({ ...SUCCESS, auditReport: { blockingIssues: [], unchanged: false } });
    expect(result.outcome).toBe("approved");
    expect(result.reasonCodes).toEqual([]);
    expect(OUTCOMES).toContain(result.outcome);
  });

  it("returns unchanged (not approved, not rejected) when every gate passes but the sha matches the reference", () => {
    const result = computeOutcome({ ...SUCCESS, auditReport: { blockingIssues: [], unchanged: true } });
    expect(result.outcome).toBe("unchanged");
    expect(result.reasonCodes).toEqual([]);
  });

  it("returns error when the download itself fails, before any gate reaches a verdict", () => {
    const result = computeOutcome({ ...SUCCESS, downloadOutcome: "failure" });
    expect(result.outcome).toBe("error");
    expect(result.reasonCodes).toEqual(["DOWNLOAD_FAILED"]);
  });

  it("returns rejected (not error) when the cheap structural pre-checks fail", () => {
    const result = computeOutcome({ ...SUCCESS, verifyOutcome: "failure" });
    expect(result.outcome).toBe("rejected");
    expect(result.reasonCodes).toContain("CANDIDATE_STRUCTURE_REJECTED");
  });

  it("returns rejected (not error) when the audit step fails with a clean report", () => {
    const result = computeOutcome({
      ...SUCCESS,
      auditOutcome: "failure",
      auditReport: { blockingIssues: [{ code: "route_coverage_below_minimum" }], unchanged: false }
    });
    expect(result.outcome).toBe("rejected");
    expect(result.reasonCodes).toEqual(["ROUTE_COVERAGE_BELOW_MINIMUM"]);
  });

  it("returns error (not rejected) when the audit step fails without ever producing a report", () => {
    const result = computeOutcome({ ...SUCCESS, auditOutcome: "failure", auditReport: undefined });
    expect(result.outcome).toBe("error");
    expect(result.reasonCodes).toEqual(["AUDIT_CRASHED"]);
  });

  it("returns error when an accepted candidate's contract-extraction step fails unexpectedly", () => {
    const result = computeOutcome({
      ...SUCCESS,
      auditReport: { blockingIssues: [], unchanged: false },
      auditCountsOutcome: "failure"
    });
    expect(result.outcome).toBe("error");
    expect(result.reasonCodes).toEqual(["AUDIT_COUNTS_FAILED"]);
  });

  it("returns error when the validator process itself does not complete (not a policy rejection)", () => {
    const result = computeOutcome({
      ...SUCCESS,
      auditReport: { blockingIssues: [], unchanged: false },
      validatorRunOutcome: "failure"
    });
    expect(result.outcome).toBe("error");
    expect(result.reasonCodes).toEqual(["VALIDATOR_RUN_FAILED"]);
  });

  it("returns rejected (not error) when the validator-policy gate cleanly rejects", () => {
    const result = computeOutcome({
      ...SUCCESS,
      auditReport: { blockingIssues: [], unchanged: false },
      validatorPolicyOutcome: "failure",
      validatorPolicyResult: { blockingIssues: [{ code: "validator_new_error_code" }] }
    });
    expect(result.outcome).toBe("rejected");
    expect(result.reasonCodes).toEqual(["VALIDATOR_NEW_ERROR_CODE"]);
  });

  it("returns error when the validator-policy step fails without ever producing a result", () => {
    const result = computeOutcome({
      ...SUCCESS,
      auditReport: { blockingIssues: [], unchanged: false },
      validatorPolicyOutcome: "failure",
      validatorPolicyResult: undefined
    });
    expect(result.outcome).toBe("error");
    expect(result.reasonCodes).toEqual(["VALIDATOR_POLICY_CRASHED"]);
  });

  it("still returns a well-formed result (fail closed, never crashes) with no inputs at all", () => {
    const result = computeOutcome();
    expect(OUTCOMES).toContain(result.outcome);
    expect(Array.isArray(result.reasonCodes)).toBe(true);
  });
});
