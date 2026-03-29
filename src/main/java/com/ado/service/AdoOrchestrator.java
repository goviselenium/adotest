package com.ado.service;

import com.ado.config.AdoConfig;
import com.ado.model.BugPayload;
import com.ado.model.TestPointInfo;
import com.ado.model.TestRunResult;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;

/**
 * AdoOrchestrator — Single facade the TestNG Listener talks to.
 *
 * Coordinates the three services:
 *   AdoQueryService  — resolves Suite ID, Point ID, Run ID
 *   AdoUpdateService — updates Run Result, Test Point, Expected Result,
 *                      attaches screenshot, adds comment
 *   AdoBugService    — creates Bug work item, attaches screenshot, links to TC
 *
 * Usage (called by TestNGListener):
 *
 *   // Suite start
 *   orchestrator.startRun(testCaseIds, runName);
 *
 *   // After each test
 *   orchestrator.recordResult(result);
 *
 *   // Suite finish
 *   orchestrator.completeRun();
 */
public class AdoOrchestrator {

    private static final Logger log = LogManager.getLogger(AdoOrchestrator.class);
    private static AdoOrchestrator instance;

    private final AdoQueryService  queryService;
    private final AdoUpdateService updateService;
    private final AdoBugService    bugService;
    private final AdoConfig        cfg;

    private int runId = -1;

    private AdoOrchestrator() {
        this.queryService  = new AdoQueryService();
        this.updateService = new AdoUpdateService();
        this.bugService    = new AdoBugService();
        this.cfg           = AdoConfig.get();
    }

    public static AdoOrchestrator get() {
        if (instance == null) {
            synchronized (AdoOrchestrator.class) {
                if (instance == null) instance = new AdoOrchestrator();
            }
        }
        return instance;
    }

    // =========================================================================
    // Called once — ISuiteListener.onStart()
    // =========================================================================

    /**
     * Creates the Test Run in Azure DevOps and registers all test case point IDs.
     * Must be called before any recordResult() calls.
     *
     * @param testCaseIds All @AzureTestCase IDs collected from the test suite
     * @param runName     Display name for this Test Run
     */
    public void startRun(List<Integer> testCaseIds, String runName) {
        if (!cfg.adoEnabled()) {
            log.info("ℹ ADO integration disabled (ado.enabled=false). Skipping.");
            return;
        }
        if (testCaseIds.isEmpty()) {
            log.warn("⚠ No @AzureTestCase IDs collected — ADO run not created.");
            return;
        }
        log.info("▶ Starting ADO Test Run. Plan={} | TCs={}", cfg.testPlanId(), testCaseIds);
        runId = queryService.createRunAndRegisterPoints(testCaseIds, runName);
    }

    // =========================================================================
    // Called after each test — ITestListener.onTestSuccess/Failure/Skipped
    // =========================================================================

    /**
     * Records a single test result into Azure DevOps:
     *   1. Updates Run Result (outcome + duration + error)
     *   2. Updates Test Point outcome in the Test Plan
     *   3. Writes Expected Result back to the Test Case work item
     *   4. Attaches screenshot to Run Result (failures only)
     *   5. Adds failure comment to Test Case Discussion (failures only)
     *   6. Files a Bug work item (failures only)
     */
    public void recordResult(TestRunResult result) {
        if (!cfg.adoEnabled() || runId == -1) return;

        TestPointInfo info = queryService.resolveForTestCase(result.getTestCaseId());

        // Steps 1–5
        updateService.applyTestResult(runId, info, result);

        // Step 6 — auto-file bug on failure
        if ("Failed".equalsIgnoreCase(result.getOutcome())) {
            BugPayload bug = BugPayload.builder()
                    .title(result.getTestCaseTitle())
                    .errorMessage(result.getErrorMessage())
                    .reproSteps(result.getStackTrace())
                    .screenshotB64(result.getScreenshotB64())
                    .severity(result.getBugSeverity())
                    .areaPath(cfg.bugAreaPath())
                    .iterationPath(cfg.bugIterPath())
                    .assignedTo(cfg.bugAssignedTo())
                    .tags(result.getBugTags())
                    .linkedTestCaseId(result.getTestCaseId())
                    .build();

            bugService.fileFailureBug(bug);
        }
    }

    // =========================================================================
    // Called once — ISuiteListener.onFinish()
    // =========================================================================

    public void completeRun() {
        if (!cfg.adoEnabled() || runId == -1) return;
        updateService.completeRun(runId);
    }

    public int getRunId() { return runId; }
}
