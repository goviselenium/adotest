package com.ado.service;

import com.ado.client.RestAssuredClient;
import com.ado.config.AdoConfig;
import com.ado.model.TestPointInfo;
import com.ado.model.TestRunResult;
import io.restassured.response.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * AdoUpdateService — Writes test outcomes back into Azure DevOps.
 *
 * Per test completion, this service performs (in order):
 *
 *  1. updateRunResult()
 *       PATCH /test/runs/{runId}/results
 *       Updates the Test Run Result: outcome, duration, errorMessage, completedDate
 *
 *  2. updateTestPointOutcome()
 *       PATCH /testplan/Plans/{planId}/Suites/{suiteId}/TestPoint/{pointId}
 *       Updates the Test Point outcome so the "Latest Outcome" column in the
 *       Test Plan reflects the automated result (Passed / Failed / etc.)
 *
 *  3. updateExpectedResult()
 *       PATCH /wit/workItems/{testCaseId}
 *       Writes the @AzureTestCase.expectedResult value back into the
 *       Test Case work item's "Microsoft.VSTS.Common.ExpectedResult" field
 *
 *  4. attachScreenshotToRunResult()    [failures only]
 *       POST /test/runs/{runId}/results/{resultId}/attachments
 *       Uploads the PNG as an attachment visible in the Run Result's
 *       Attachments tab
 *
 *  5. addCommentToTestCase()           [failures only]
 *       POST /wit/workItems/{testCaseId}/comments
 *       Appends the failure message + env info to the Test Case Discussion
 */
public class AdoUpdateService {

    private static final Logger log = LogManager.getLogger(AdoUpdateService.class);
    private final RestAssuredClient http = RestAssuredClient.get();
    private final AdoConfig cfg          = AdoConfig.get();
    private final int planId             = cfg.testPlanId();

    // =========================================================================
    // MAIN ENTRY POINT — called by AdoOrchestrator after each test
    // =========================================================================

    public void applyTestResult(int runId, TestPointInfo info, TestRunResult result) {
        if (info == null) {
            log.warn("⚠ No point info for TC {} — skipping ADO update", result.getTestCaseId());
            return;
        }

        log.info("── Updating ADO for TC {} | outcome={} | suite={} | point={} | result={}",
                info.getTestCaseId(), result.getOutcome(),
                info.getSuiteId(), info.getPointId(), info.getRunResultId());

        // 1. Update the Test Run Result record
        updateRunResult(runId, info.getRunResultId(), result);

        // 2. Update the Test Point outcome in the Test Plan
        updateTestPointOutcome(info.getSuiteId(), info.getPointId(), result.getOutcome());

        // 3. Write expected result back to the Test Case work item
        if (result.getExpectedResult() != null && !result.getExpectedResult().isBlank()) {
            updateExpectedResult(info.getTestCaseId(), result.getExpectedResult());
        }

        // 4 & 5 — failure-only actions
        if ("Failed".equalsIgnoreCase(result.getOutcome())) {
            if (result.getScreenshotB64() != null) {
                attachScreenshotToRunResult(runId, info.getRunResultId(),
                        result.getTestCaseTitle(), result.getScreenshotB64());
            }
            addCommentToTestCase(info.getTestCaseId(), result);
        }
    }

    // =========================================================================
    // 1. UPDATE TEST RUN RESULT
    // =========================================================================

    private void updateRunResult(int runId, int resultId, TestRunResult r) {
        if (resultId == -1) { log.warn("⚠ No runResultId — skipping updateRunResult"); return; }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id",            resultId);
        result.put("outcome",       r.getOutcome());
        result.put("state",         "Completed");
        result.put("durationInMs",  r.getDurationMs());
        result.put("completedDate", nowIso());

        if (r.getErrorMessage() != null && !r.getErrorMessage().isBlank()) {
            String truncated = truncate(r.getErrorMessage(), 1000);
            result.put("errorMessage", truncated);
            result.put("comment",      "Automated result: " + truncated);
        }

        Response resp = http.spec()
                .body(List.of(result))
                .patch("/test/runs/{runId}/results", runId);
        http.assertSuccess(resp, "updateRunResult resultId=" + resultId);
    }

    // =========================================================================
    // 2. UPDATE TEST POINT OUTCOME (Test Plan column)
    // =========================================================================

    /**
     * PATCH /testplan/Plans/{planId}/Suites/{suiteId}/TestPoint/{pointId}
     *
     * This updates the "Latest Outcome" column visible when you open the
     * Test Plan and look at the Test Suite's list of test cases.
     */
    private void updateTestPointOutcome(int suiteId, int pointId, String outcome) {
        String pointOutcome = mapOutcome(outcome);

        Map<String, Object> results = Map.of("outcome", pointOutcome);
        Map<String, Object> body    = Map.of("results", results);

        Response resp = http.spec()
                .body(body)
                .patch("/testplan/Plans/{planId}/Suites/{suiteId}/TestPoint/{pointId}",
                        planId, suiteId, pointId);
        http.assertSuccess(resp,
                "updateTestPointOutcome suiteId=" + suiteId + " pointId=" + pointId);
        log.info("✅ Test Point {} → outcome='{}'", pointId, pointOutcome);
    }

    // =========================================================================
    // 3. UPDATE EXPECTED RESULT ON TEST CASE WORK ITEM
    // =========================================================================

    /**
     * PATCH /wit/workItems/{testCaseId}
     * Uses JSON Patch format required by the Work Items API.
     *
     * Field: Microsoft.VSTS.Common.ExpectedResult
     * This is the "Expected Result" field visible in the Test Case steps section.
     */
    private void updateExpectedResult(int testCaseId, String expectedResult) {
        List<Map<String, Object>> patch = List.of(
                Map.of("op",    "add",
                       "path",  "/fields/Microsoft.VSTS.Common.ExpectedResult",
                       "value", expectedResult)
        );

        Response resp = http.specWit()
                .body(patch)
                .patch("/wit/workItems/{testCaseId}", testCaseId);
        http.assertSuccess(resp, "updateExpectedResult TC=" + testCaseId);
        log.info("✅ Expected result updated on TC {}", testCaseId);
    }

    // =========================================================================
    // 4. ATTACH SCREENSHOT TO TEST RUN RESULT
    // =========================================================================

    /**
     * POST /test/runs/{runId}/results/{resultId}/attachments
     *
     * The screenshot is Base64-encoded and sent as the "stream" field.
     * It appears under the Test Run Result → Attachments tab in Azure DevOps.
     * api-version 5.0 is used as this is the stable attachments endpoint.
     */
    public void attachScreenshotToRunResult(int runId, int resultId,
                                             String testCaseTitle, String screenshotB64) {
        if (resultId == -1) { log.warn("⚠ No resultId — skipping screenshot attach"); return; }

        String fileName = testCaseTitle.replaceAll("[^a-zA-Z0-9_\\-]", "_")
                + "_failure_" + System.currentTimeMillis() + ".png";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("attachmentType", "GeneralAttachment");
        body.put("comment",        "Failure screenshot — automated capture");
        body.put("fileName",       fileName);
        body.put("stream",         screenshotB64);

        Response resp = http.specAttachment()
                .body(body)
                .post("/test/runs/{runId}/results/{resultId}/attachments", runId, resultId);
        http.assertSuccess(resp, "attachScreenshot resultId=" + resultId);
        log.info("📎 Screenshot '{}' attached to result {}", fileName, resultId);
    }

    // =========================================================================
    // 5. ADD COMMENT TO TEST CASE WORK ITEM
    // =========================================================================

    /**
     * POST /wit/workItems/{testCaseId}/comments  (api-version 7.1-preview.3)
     *
     * Appends a formatted failure comment to the Test Case's Discussion section
     * in Azure DevOps Boards. Visible to the team without opening the Test Plan.
     */
    private void addCommentToTestCase(int testCaseId, TestRunResult r) {
        String html = "<b>🔴 Automated Test Failure</b><br/>"
                + "<b>Environment:</b> " + cfg.env().toUpperCase() + "<br/>"
                + "<b>Browser:</b> " + cfg.browser() + "<br/>"
                + "<b>Test:</b> " + r.getTestCaseTitle() + "<br/>"
                + "<b>Error:</b><pre>" + truncate(r.getErrorMessage(), 800) + "</pre>";

        Map<String, String> body = Map.of("text", html);

        Response resp = http.specComments()
                .body(body)
                .post("/wit/workItems/{testCaseId}/comments", testCaseId);
        http.assertSuccess(resp, "addComment TC=" + testCaseId);
        log.info("💬 Failure comment added to TC work item {}", testCaseId);
    }

    // =========================================================================
    // COMPLETE RUN
    // =========================================================================

    public void completeRun(int runId) {
        if (runId == -1) return;
        Map<String, Object> body = Map.of(
                "state",         "Completed",
                "completedDate", nowIso()
        );
        Response resp = http.spec().body(body).patch("/test/runs/{runId}", runId);
        http.assertSuccess(resp, "completeRun runId=" + runId);
        log.info("✅ Test Run {} marked Completed.", runId);
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private String mapOutcome(String outcome) {
        return switch (outcome.toLowerCase()) {
            case "passed"      -> "passed";
            case "failed"      -> "failed";
            case "blocked"     -> "blocked";
            case "notexecuted" -> "notApplicable";
            default            -> "notApplicable";
        };
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    private String nowIso() {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(ZoneOffset.UTC).format(Instant.now());
    }
}
