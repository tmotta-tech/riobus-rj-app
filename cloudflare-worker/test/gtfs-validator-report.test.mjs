import { describe, expect, it } from "vitest";
import {
  ALWAYS_SYSTEM_ERROR_CODES,
  DEFAULT_TOLERANCE,
  evaluateValidatorReport,
  normalizeNotices
} from "../scripts/gtfs-validator-report.mjs";
import policy from "../config/gtfs-validator-policy.json";
import approveBaseline from "./fixtures/gtfs/validator-reports/approve-baseline.report.json";
import rejectNewCode from "./fixtures/gtfs/validator-reports/reject-new-code.report.json";
import rejectIncrease from "./fixtures/gtfs/validator-reports/reject-increase.report.json";
import systemErrorsReport from "./fixtures/gtfs/validator-reports/system-errors.json";

describe("interpretacao do relatorio do MobilityData Validator (Bloqueio 1)", () => {
  it("approves the documented August baseline (760 errors, all trip_distance_exceeds_shape_distance)", () => {
    const result = evaluateValidatorReport({ report: approveBaseline, policy });
    expect(result.accepted).toBe(true);
    expect(result.blockingIssues).toEqual([]);
    expect(result.summary.counts).toMatchObject({ errorCodes: 1, errorTotal: 760, warningCodes: 1, warningTotal: 7761 });
    // Never leak sampleNotices (raw IDs/coordinates) into the summary.
    expect(JSON.stringify(result.summary)).not.toContain("sampleNotices");
  });

  it("rejects a brand-new ERROR code not present in the policy allowlist", () => {
    const result = evaluateValidatorReport({ report: rejectNewCode, policy });
    expect(result.accepted).toBe(false);
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("validator_new_error_code");
    expect(result.blockingIssues.find((entry) => entry.code === "validator_new_error_code").details.code).toBe("foreign_key_violation");
  });

  it("rejects an increase in an allowed ERROR code beyond its tolerance", () => {
    const result = evaluateValidatorReport({ report: rejectIncrease, policy });
    expect(result.accepted).toBe(false);
    const found = result.blockingIssues.find((entry) => entry.code === "validator_error_increase");
    expect(found).toBeTruthy();
    expect(found.details).toMatchObject({ totalNotices: 900, baselineCount: 760, maxAllowed: 836 });
  });

  it("accepts a count exactly at the tolerance ceiling and rejects one above it", () => {
    const atCeiling = evaluateValidatorReport({
      report: { notices: [{ code: "trip_distance_exceeds_shape_distance", severity: "ERROR", totalNotices: 836 }] },
      policy
    });
    expect(atCeiling.accepted).toBe(true);

    const aboveCeiling = evaluateValidatorReport({
      report: { notices: [{ code: "trip_distance_exceeds_shape_distance", severity: "ERROR", totalNotices: 837 }] },
      policy
    });
    expect(aboveCeiling.accepted).toBe(false);
  });

  it("rejects a system_errors.json that reports internal notices", () => {
    const result = evaluateValidatorReport({ report: approveBaseline, systemErrors: systemErrorsReport, policy });
    expect(result.accepted).toBe(false);
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("validator_system_error");
  });

  it("rejects an unparsable system_errors.json rather than silently ignoring it", () => {
    const result = evaluateValidatorReport({ report: approveBaseline, systemErrors: { unparsable: true }, policy });
    expect(result.accepted).toBe(false);
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("validator_system_error");
  });

  it("treats a known internal-failure code embedded directly in report.json as a system error", () => {
    const report = { notices: [{ code: ALWAYS_SYSTEM_ERROR_CODES[0], severity: "ERROR", totalNotices: 1 }] };
    const result = evaluateValidatorReport({ report, policy });
    expect(result.accepted).toBe(false);
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("validator_system_error");
  });

  it("does not gate on system errors at all when no system_errors.json was supplied", () => {
    const result = evaluateValidatorReport({ report: approveBaseline, systemErrors: undefined, policy });
    expect(result.accepted).toBe(true);
  });

  it("rejects a missing or unparsable report.json instead of crashing", () => {
    expect(evaluateValidatorReport({ report: undefined, policy }).accepted).toBe(false);
    expect(evaluateValidatorReport({ report: null, policy }).accepted).toBe(false);
    expect(evaluateValidatorReport({ report: { unparsable: true }, policy }).accepted).toBe(false);
    expect(evaluateValidatorReport({ report: {}, policy }).blockingIssues.map((e) => e.code)).toContain("validator_report_missing");
  });

  it("reports warning totals/codes without blocking, and flags an increase past the configured ratio", () => {
    const withinRatio = evaluateValidatorReport({
      report: {
        notices: [
          { code: "trip_distance_exceeds_shape_distance", severity: "ERROR", totalNotices: 760 },
          { code: "unknown_column", severity: "WARNING", totalNotices: 11640 } // 1.5x baseline exactly
        ]
      },
      policy
    });
    expect(withinRatio.accepted).toBe(true);
    expect(withinRatio.warnings.map((entry) => entry.code)).not.toContain("validator_warning_total_increase");

    const overRatio = evaluateValidatorReport({
      report: {
        notices: [
          { code: "trip_distance_exceeds_shape_distance", severity: "ERROR", totalNotices: 760 },
          { code: "unknown_column", severity: "WARNING", totalNotices: 20000 }
        ]
      },
      policy
    });
    expect(overRatio.accepted).toBe(true);
    expect(overRatio.warnings.map((entry) => entry.code)).toContain("validator_warning_total_increase");
  });

  it("tolerates unknown/extra fields and drops malformed notice entries defensively", () => {
    const result = normalizeNotices({
      notices: [
        { code: "ok_code", severity: "warning", totalNotices: 3, sampleNotices: [], extraField: "ignored" },
        { code: "", severity: "ERROR", totalNotices: 1 }, // dropped: empty code
        { code: "bad_severity", severity: "CRITICAL", totalNotices: 1 }, // dropped: unknown severity
        { code: "bad_count", severity: "INFO", totalNotices: "not-a-number" } // dropped: bad count
      ],
      extraTopLevelField: { anything: true }
    });
    expect(result).toEqual([{ code: "ok_code", severity: "WARNING", totalNotices: 3 }]);
  });

  it("uses the policy tolerance by default and allows an explicit override", () => {
    const report = { notices: [{ code: "trip_distance_exceeds_shape_distance", severity: "ERROR", totalNotices: 800 }] };
    expect(evaluateValidatorReport({ report, policy: { allowedErrorCodes: { trip_distance_exceeds_shape_distance: { baselineCount: 760 } } } }).accepted).toBe(true);
    expect(DEFAULT_TOLERANCE).toBeGreaterThan(0);
    const strict = evaluateValidatorReport({
      report,
      policy: { allowedErrorCodes: { trip_distance_exceeds_shape_distance: { baselineCount: 760 } } },
      tolerance: 0
    });
    expect(strict.accepted).toBe(false);
  });
});
