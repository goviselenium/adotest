package com.ado.service;

import com.ado.client.RestAssuredClient;
import com.ado.config.AdoConfig;
import com.ado.model.TestPointInfo;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AdoQueryService — Resolves all Azure DevOps identifiers needed before
 * test results can be written.
 *
 * ─────────────────────────────────────────────────────────────────────
 *  HOW Suite ID, Point ID and Run ID are resolved
 * ─────────────────────────────────────────────────────────────────────
 *
 *  Azure DevOps Test Plans hierarchy:
 *
 *    Test Plan  (numeric ID — configured as ado.test.plan.id)
 *      └── Test Suite  (numeric ID — container grouping Test Cases)
 *            └── Test Point  (numeric ID — the INTERSECTION of:
 *                                Test Case + Test Suite + Configuration)
 *                  └── Test Case  (work item, numeric ID e.g. 101)
 *
 *  Step 1 — getAllSuites()
 *    GET /testplan/Plans/{planId}/suites
 *    Returns all suites under the plan. Cached once per run.
 *    Gives us: suiteId + suiteName
 *
 *  Step 2 — getTestPoints(suiteId)
 *    GET /testplan/Plans/{planId}/suites/{suiteId}/testpoint
 *    Returns test points in a suite. Each point contains:
 *      - point.id          → Point ID
 *      - testCase.id       → Test Case work item ID
 *      - testCase.name     → Test Case title
 *    Cached per suiteId.
 *
 *  Step 3 — resolveForTestCase(testCaseId)
 *    Walks all suites → finds the test point for this Test Case.
 *    Returns TestPointInfo{suiteId, pointId, testCaseId, runResultId}
 *    Cached per testCaseId so it is only resolved once per session.
 *
 *  Step 4 — createTestRun()
 *    POST /test/runs
 *    Returns runId — used for all result and attachment operations.
 *
 *  Step 5 — addTestPointsToRun(runId, pointIds)
 *    POST /test/runs/{runId}/results
 *    Registers each test point in the run, receiving result IDs back.
 *    Result ID is stored in TestPointInfo.runResultId.
 *
 * ─────────────────────────────────────────────────────────────────────
 */
public class AdoQueryService {

    private static final Logger log = LogManager.getLogger(AdoQueryService.class);
    private final RestAssuredClient http = RestAssuredClient.get();
    private final AdoConfig cfg = AdoConfig.get();
    private final int planId = cfg.testPlanId();

    // Caches
    private final Map<Integer, TestPointInfo> pointCache  = new ConcurrentHashMap<>();
    private final Map<Integer, List<Map<String, Object>>> suitePointsCache = new ConcurrentHashMap<>();
    private List<Map<String, Object>> allSuitesCache;

    private int testRunId = -1;

    // =========================================================================
    // PUBLIC — called by AdoOrchestrator
    // =========================================================================

    /**
     * Creates a Test Run under the configured plan, registers all provided
     * test case IDs as results in that run, and populates TestPointInfo.runResultId
     * for each one.
     *
     * @param testCaseIds List of Test Case work item IDs to include in this run
     * @param runName     Display name for the run in Azure DevOps
     * @return the created run ID, or -1 on failure
     */
    public int createRunAndRegisterPoints(List<Integer> testCaseIds, String runName) {
        // 1. Resolve all test points so we have pointIds
        List<Integer> pointIds = new ArrayList<>();
        for (int tcId : testCaseIds) {
            TestPointInfo info = resolveForTestCase(tcId);
            if (info != null) pointIds.add(info.getPointId());
        }

        if (pointIds.isEmpty()) {
            log.warn("⚠ No test points resolved — test run not created.");
            return -1;
        }

        // 2. Create the Test Run
        testRunId = createTestRun(runName, pointIds);
        if (testRunId == -1) return -1;

        // 3. Retrieve the result IDs assigned by Azure DevOps and cache them
        populateRunResultIds(testCaseIds);

        return testRunId;
    }

    /**
     * Returns cached TestPointInfo for a given Test Case ID.
     * Resolves on first call, cached thereafter.
     */
    public TestPointInfo resolveForTestCase(int testCaseId) {
        return pointCache.computeIfAbsent(testCaseId, this::resolveFromAdo);
    }

    public int getTestRunId() { return testRunId; }

    // =========================================================================
    // PRIVATE — resolution logic
    // =========================================================================

    /**
     * Resolves suiteId + pointId for a Test Case by walking plan suites.
     * Called once per test case, result cached in pointCache.
     */
    private TestPointInfo resolveFromAdo(int testCaseId) {
        List<Map<String, Object>> suites = getAllSuites();
        for (Map<String, Object> suite : suites) {
            int    suiteId   = (Integer) suite.get("id");
            String suiteName = (String)  suite.get("name");
            List<Map<String, Object>> points = getTestPointsForSuite(suiteId);

            for (Map<String, Object> point : points) {
                // testCase node inside each point
                Map<String, Object> tc = (Map<String, Object>) point.get("testCase");
                if (tc == null) continue;

                int pointTcId = Integer.parseInt(tc.get("id").toString());
                if (pointTcId == testCaseId) {
                    int pointId = Integer.parseInt(point.get("id").toString());
                    String title = tc.getOrDefault("name", "TC-" + testCaseId).toString();

                    TestPointInfo info = TestPointInfo.builder()
                            .testCaseId(testCaseId)
                            .suiteId(suiteId)
                            .suiteIdName(suiteName)
                            .pointId(pointId)
                            .testCaseTitle(title)
                            .runResultId(-1)  // populated after run creation
                            .build();

                    log.info("🔍 Resolved TC {}: suiteId={} ('{}'), pointId={}",
                            testCaseId, suiteId, suiteName, pointId);
                    return info;
                }
            }
        }
        log.warn("⚠ TC {} not found in any suite under Plan {}", testCaseId, planId);
        return null;
    }

    /**
     * GET /testplan/Plans/{planId}/suites — returns all suites under the plan.
     * Cached after first call.
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getAllSuites() {
        if (allSuitesCache != null) return allSuitesCache;

        Response resp = http.spec()
                .get("/testplan/Plans/{planId}/suites", planId);
        http.assertSuccess(resp, "getAllSuites");

        JsonPath jp = resp.jsonPath();
        allSuitesCache = jp.getList("value", Map.class);
        log.info("📋 Found {} suite(s) under Plan {}", allSuitesCache.size(), planId);
        return allSuitesCache;
    }

    /**
     * GET /testplan/Plans/{planId}/suites/{suiteId}/testpoint
     * Returns all test points in a suite. Cached per suiteId.
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getTestPointsForSuite(int suiteId) {
        return suitePointsCache.computeIfAbsent(suiteId, id -> {
            Response resp = http.spec()
                    .queryParam("includePointDetails", true)
                    .get("/testplan/Plans/{planId}/suites/{suiteId}/testpoint",
                            planId, id);
            http.assertSuccess(resp, "getTestPoints suite=" + id);
            JsonPath jp = resp.jsonPath();
            List<Map<String, Object>> points = jp.getList("value", Map.class);
            log.info("  Suite {}: {} test point(s)", id, points == null ? 0 : points.size());
            return points != null ? points : Collections.emptyList();
        });
    }

    /**
     * POST /test/runs — creates the Test Run under the plan.
     * Includes the list of pointIds so Azure DevOps creates result slots.
     */
    private int createTestRun(String runName, List<Integer> pointIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name",        runName);
        body.put("isAutomated", true);
        body.put("startedDate", nowIso());
        body.put("plan",        Map.of("id", planId));
        body.put("pointIds",    pointIds);

        Response resp = http.spec()
                .body(body)
                .post("/test/runs");
        http.assertSuccess(resp, "createTestRun");

        int runId = resp.jsonPath().getInt("id");
        log.info("✅ Test Run created. ID={} | Name={} | Points={}", runId, runName, pointIds);
        return runId;
    }

    /**
     * After run creation, GET /test/runs/{runId}/results to retrieve the
     * result IDs Azure DevOps assigned per test point, and store them
     * in the cached TestPointInfo.runResultId.
     */
    @SuppressWarnings("unchecked")
    private void populateRunResultIds(List<Integer> testCaseIds) {
        if (testRunId == -1) return;

        Response resp = http.spec()
                .get("/test/runs/{runId}/results", testRunId);
        http.assertSuccess(resp, "getRunResults");

        List<Map<String, Object>> results = resp.jsonPath().getList("value", Map.class);
        if (results == null) return;

        for (Map<String, Object> r : results) {
            Map<String, Object> tcNode = (Map<String, Object>) r.get("testCase");
            if (tcNode == null) continue;

            int tcId     = Integer.parseInt(tcNode.get("id").toString());
            int resultId = Integer.parseInt(r.get("id").toString());

            TestPointInfo info = pointCache.get(tcId);
            if (info != null) {
                info.setRunResultId(resultId);
                log.info("  TC {} → runResultId={}", tcId, resultId);
            }
        }
    }

    private String nowIso() {
        return java.time.format.DateTimeFormatter
                .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(java.time.ZoneOffset.UTC)
                .format(java.time.Instant.now());
    }
}
