package com.ado.listener;

import com.aventstack.extentreports.MediaEntityBuilder;
import com.aventstack.extentreports.Status;
import com.ado.annotation.AzureTestCase;
import com.ado.config.AdoConfig;
import com.ado.model.TestRunResult;
import com.ado.service.AdoOrchestrator;
import com.ado.util.DriverManager;
import com.ado.util.ExtentManager;
import com.ado.util.ScreenshotUtil;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.testng.*;

import java.lang.reflect.Method;
import java.util.*;

/**
 * TestNGListener — Central TestNG lifecycle listener.
 *
 * onStart(suite)      → Scans all @AzureTestCase annotations → starts ADO run
 * onTestStart         → Creates Extent node
 * onTestSuccess       → Pass → Extent green → ADO Passed + update TC
 * onTestFailure       → Fail → Screenshot → Extent embed → ADO Failed + screenshot
 *                            → ADO Bug filed → ADO comment on TC
 * onTestSkipped       → Skip → Extent skip → ADO NotExecuted
 * onFinish(suite)     → Flush Extent → Complete ADO run
 *
 * Registered in testng.xml:
 *   <listener class-name="com.ado.listener.TestNGListener"/>
 */
public class TestNGListener implements ITestListener, ISuiteListener {

    private static final Logger log = LogManager.getLogger(TestNGListener.class);
    private final AdoOrchestrator ado = AdoOrchestrator.get();
    private final AdoConfig cfg       = AdoConfig.get();

    // =========================================================================
    // ISuiteListener
    // =========================================================================

    @Override
    public void onStart(ISuite suite) {
        log.info("═══════════ Suite Started: {} | ENV: {} ═══════════",
                suite.getName(), cfg.env().toUpperCase());

        // Collect all @AzureTestCase IDs from the suite so the run can be
        // created upfront with all point IDs registered
        List<Integer> tcIds = collectTestCaseIds(suite);
        log.info("Found {} @AzureTestCase(s) in suite", tcIds.size());

        String runName = cfg.testRunName()
                + " [" + cfg.env().toUpperCase() + "] — " + suite.getName();
        ado.startRun(tcIds, runName);
    }

    @Override
    public void onFinish(ISuite suite) {
        log.info("═══════════ Suite Finished: {} ═══════════", suite.getName());
        ExtentManager.flush();
        ado.completeRun();
    }

    // =========================================================================
    // ITestListener
    // =========================================================================

    @Override
    public void onTestStart(ITestResult result) {
        String name = testName(result);
        log.info("▶ START : {}", name);

        ExtentManager.createTest(name, description(result));
        ExtentManager.getTest().assignCategory(
                result.getTestClass().getRealClass().getSimpleName());
        ExtentManager.getTest().log(Status.INFO,
                "ENV: " + cfg.env().toUpperCase() + " | Browser: " + cfg.browser());

        AzureTestCase ann = getAnnotation(result);
        if (ann != null) {
            ExtentManager.getTest().log(Status.INFO,
                    "Azure Test Case: TC-" + ann.id() + " | " + ann.title());
        }
    }

    @Override
    public void onTestSuccess(ITestResult result) {
        long ms = duration(result);
        log.info("✅ PASS : {} ({}ms)", testName(result), ms);
        ExtentManager.getTest().pass("PASSED ✅ (" + ms + "ms)");

        ado.recordResult(buildResult(result, "Passed", null, null, ms));
    }

    @Override
    public void onTestFailure(ITestResult result) {
        long   ms  = duration(result);
        String err = errorMessage(result);
        String stk = stackTrace(result);
        log.error("❌ FAIL : {} | {}", testName(result), err);

        // Capture screenshot
        String b64 = ScreenshotUtil.capture();

        // Embed in Extent Report
        try {
            if (b64 != null) {
                ExtentManager.getTest().fail("FAILED ❌ (" + ms + "ms) — " + err,
                        MediaEntityBuilder.createScreenCaptureFromBase64String(b64).build());
            } else {
                ExtentManager.getTest().fail("FAILED ❌ — " + err);
            }
        } catch (Exception e) {
            ExtentManager.getTest().fail("FAILED ❌ — " + err);
        }

        if (result.getThrowable() != null) {
            ExtentManager.getTest().fail(result.getThrowable());
        }

        // Push to Azure DevOps (result + bug + screenshot + comment)
        ado.recordResult(buildResult(result, "Failed", err, stk, ms, b64));
    }

    @Override
    public void onTestSkipped(ITestResult result) {
        long ms = duration(result);
        log.warn("⏭ SKIP : {}", testName(result));
        ExtentManager.getTest().skip("SKIPPED ⏭");
        if (result.getThrowable() != null) {
            ExtentManager.getTest().skip(result.getThrowable());
        }
        ado.recordResult(buildResult(result, "NotExecuted", null, null, ms));
    }

    @Override
    public void onTestFailedButWithinSuccessPercentage(ITestResult result) {
        ExtentManager.getTest().warning("Failed within success percentage threshold.");
    }

    // =========================================================================
    // Build TestRunResult from ITestResult
    // =========================================================================

    private TestRunResult buildResult(ITestResult r, String outcome,
                                       String err, String stk, long ms) {
        return buildResult(r, outcome, err, stk, ms, null);
    }

    private TestRunResult buildResult(ITestResult r, String outcome,
                                       String err, String stk, long ms, String b64) {
        AzureTestCase ann = getAnnotation(r);
        int    tcId       = (ann != null) ? ann.id()            : -1;
        String title      = (ann != null && !ann.title().isBlank()) ? ann.title() : testName(r);
        String expected   = (ann != null) ? ann.expectedResult() : "";
        String severity   = (ann != null) ? ann.bugSeverity()   : "2 - High";
        String[] tags     = (ann != null) ? ann.bugTags()       : new String[]{};

        return TestRunResult.builder()
                .testCaseTitle(title)
                .testCaseId(tcId)
                .outcome(outcome)
                .errorMessage(err)
                .stackTrace(stk)
                .durationMs(ms)
                .screenshotB64(b64)
                .expectedResult(expected)
                .bugSeverity(severity)
                .bugTags(tags)
                .build();
    }

    // =========================================================================
    // Scan suite for all @AzureTestCase annotations
    // =========================================================================

    private List<Integer> collectTestCaseIds(ISuite suite) {
        List<Integer> ids = new ArrayList<>();
        suite.getAllMethods().forEach(method -> {
            try {
                Method m = method.getConstructorOrMethod().getMethod();
                AzureTestCase ann = m.getAnnotation(AzureTestCase.class);
                if (ann != null && ann.id() > 0) {
                    ids.add(ann.id());
                }
            } catch (Exception ignored) {}
        });
        return ids;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private AzureTestCase getAnnotation(ITestResult result) {
        try {
            return result.getMethod()
                    .getConstructorOrMethod()
                    .getMethod()
                    .getAnnotation(AzureTestCase.class);
        } catch (Exception e) { return null; }
    }

    private String testName(ITestResult result) {
        String explicit = result.getMethod().getTestName();
        if (explicit != null && !explicit.isBlank()) return explicit;
        return result.getTestClass().getRealClass().getSimpleName()
                + " - " + result.getName();
    }

    private String description(ITestResult result) {
        try {
            org.testng.annotations.Test ann = result.getMethod()
                    .getConstructorOrMethod().getMethod()
                    .getAnnotation(org.testng.annotations.Test.class);
            return (ann != null) ? ann.description() : "";
        } catch (Exception e) { return ""; }
    }

    private long duration(ITestResult r) {
        return r.getEndMillis() - r.getStartMillis();
    }

    private String errorMessage(ITestResult r) {
        return r.getThrowable() != null ? r.getThrowable().getMessage() : "Unknown error";
    }

    private String stackTrace(ITestResult r) {
        if (r.getThrowable() == null) return null;
        java.io.StringWriter sw = new java.io.StringWriter();
        r.getThrowable().printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }
}
