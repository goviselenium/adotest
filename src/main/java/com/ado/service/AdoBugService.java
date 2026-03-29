package com.ado.service;

import com.ado.client.RestAssuredClient;
import com.ado.config.AdoConfig;
import com.ado.model.BugPayload;
import io.restassured.response.Response;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;

/**
 * AdoBugService — Auto-creates a Bug work item in Azure DevOps Boards
 * when a test fails, then links it to the failed Test Case.
 *
 * Bug creation flow:
 *
 *  1. createBug(payload)
 *       POST /wit/workItems/$Bug  (json-patch+json)
 *       Sets: Title, Repro Steps, System Info, Severity, Area Path,
 *             Iteration Path, Tags, Assigned To
 *       Returns: bugId
 *
 *  2. attachScreenshotToBug(bugId, screenshotB64)
 *       POST /wit/attachments                 — uploads the PNG
 *       PATCH /wit/workItems/{bugId}          — links attachment to work item
 *
 *  3. linkBugToTestCase(bugId, testCaseId)
 *       PATCH /wit/workItems/{bugId}
 *       Creates a "Tested By" relation from the Bug → Test Case
 *
 * The Bug work item is visible in:
 *   - Azure DevOps Boards → Work Items
 *   - The Test Case work item's "Related Work" section
 *   - The failed Test Run Result's linked bugs panel
 */
public class AdoBugService {

    private static final Logger log = LogManager.getLogger(AdoBugService.class);
    private final RestAssuredClient http = RestAssuredClient.get();
    private final AdoConfig cfg          = AdoConfig.get();

    // Track already-filed bugs to prevent duplicates within one run
    private final Set<String> filedBugs = new HashSet<>();

    // =========================================================================
    // PUBLIC — called by AdoOrchestrator on test failure
    // =========================================================================

    /**
     * Creates a Bug for the failed test, attaches the screenshot, and links
     * the Bug to the Test Case work item.
     *
     * @param payload All data needed to create the bug
     * @return the created Bug work item ID, or -1 on failure
     */
    public int fileFailureBug(BugPayload payload) {
        // Prevent duplicate bugs for the same test in one run
        if (filedBugs.contains(payload.getTitle())) {
            log.info("⏭ Bug already filed for '{}' — skipping duplicate", payload.getTitle());
            return -1;
        }

        log.info("🐛 Filing bug for: {}", payload.getTitle());

        // 1. Create the Bug work item
        int bugId = createBug(payload);
        if (bugId == -1) return -1;

        filedBugs.add(payload.getTitle());

        // 2. Attach screenshot to the Bug
        if (payload.getScreenshotB64() != null) {
            attachScreenshotToBug(bugId, payload.getTitle(), payload.getScreenshotB64());
        }

        // 3. Link the Bug to the Test Case ("Tested By" relation)
        if (payload.getLinkedTestCaseId() > 0) {
            linkBugToTestCase(bugId, payload.getLinkedTestCaseId());
        }

        log.info("✅ Bug #{} filed and linked to TC {}", bugId, payload.getLinkedTestCaseId());
        return bugId;
    }

    // =========================================================================
    // 1. CREATE BUG WORK ITEM
    // =========================================================================

    /**
     * POST /wit/workItems/$Bug
     *
     * Uses JSON Patch format. Fields mapped:
     *   System.Title                          → "[AUTOBUG] <testName>"
     *   Microsoft.VSTS.TCM.ReproSteps         → HTML repro steps with error
     *   Microsoft.VSTS.TCM.SystemInfo         → OS, browser, env
     *   Microsoft.VSTS.Common.Severity        → "2 - High" etc.
     *   System.AreaPath                       → from config ado.bug.area.path
     *   System.IterationPath                  → from config ado.bug.iteration.path
     *   System.AssignedTo                     → from config ado.bug.assigned.to
     *   System.Tags                           → semicolon-separated tag list
     */
    private int createBug(BugPayload payload) {
        List<Map<String, Object>> patch = new ArrayList<>();

        addPatch(patch, "System.Title",
                "[AUTOBUG] " + payload.getTitle());

        addPatch(patch, "Microsoft.VSTS.TCM.ReproSteps",
                buildReproSteps(payload));

        addPatch(patch, "Microsoft.VSTS.TCM.SystemInfo",
                buildSystemInfo());

        addPatch(patch, "Microsoft.VSTS.Common.Severity",
                payload.getSeverity());

        addPatch(patch, "System.AreaPath",
                payload.getAreaPath().isBlank() ? cfg.project() : payload.getAreaPath());

        addPatch(patch, "System.IterationPath",
                payload.getIterationPath().isBlank() ? cfg.project() : payload.getIterationPath());

        if (!payload.getAssignedTo().isBlank()) {
            addPatch(patch, "System.AssignedTo", payload.getAssignedTo());
        }

        if (payload.getTags() != null && payload.getTags().length > 0) {
            addPatch(patch, "System.Tags",
                    String.join("; ", payload.getTags()) + "; AutoBug; " + cfg.env().toUpperCase());
        } else {
            addPatch(patch, "System.Tags", "AutoBug; " + cfg.env().toUpperCase());
        }

        // Bug state
        addPatch(patch, "System.State", "Active");

        Response resp = http.specWit()
                .body(patch)
                .post("/wit/workItems/$Bug");
        http.assertSuccess(resp, "createBug");

        int bugId = resp.jsonPath().getInt("id");
        log.info("🐛 Bug work item created. ID={}", bugId);
        return bugId;
    }

    // =========================================================================
    // 2. ATTACH SCREENSHOT TO BUG
    // =========================================================================

    /**
     * Two-step process:
     *   a) POST /wit/attachments?fileName=X  → uploads the PNG, returns attachment URL
     *   b) PATCH /wit/workItems/{bugId}      → adds the attachment URL as a relation
     */
    private void attachScreenshotToBug(int bugId, String testTitle, String screenshotB64) {
        String fileName = testTitle.replaceAll("[^a-zA-Z0-9_\\-]", "_")
                + "_bug_screenshot_" + System.currentTimeMillis() + ".png";

        // Step a: Upload the attachment
        byte[] pngBytes = Base64.getDecoder().decode(screenshotB64);

        Response uploadResp = http.specWit()
                .header("Content-Type", "application/octet-stream")
                .queryParam("fileName", fileName)
                .body(pngBytes)
                .post("/wit/attachments");
        http.assertSuccess(uploadResp, "uploadAttachment");

        String attachmentUrl = uploadResp.jsonPath().getString("url");
        if (attachmentUrl == null) {
            log.warn("⚠ Attachment URL not returned — skipping link to Bug");
            return;
        }

        // Step b: Link attachment to the Bug work item
        List<Map<String, Object>> patch = List.of(Map.of(
                "op",    "add",
                "path",  "/relations/-",
                "value", Map.of(
                        "rel",        "AttachedFile",
                        "url",        attachmentUrl,
                        "attributes", Map.of("comment", "Failure screenshot")
                )
        ));

        Response linkResp = http.specWit()
                .body(patch)
                .patch("/wit/workItems/{bugId}", bugId);
        http.assertSuccess(linkResp, "linkScreenshotToBug bugId=" + bugId);
        log.info("📎 Screenshot '{}' attached to Bug #{}", fileName, bugId);
    }

    // =========================================================================
    // 3. LINK BUG TO TEST CASE
    // =========================================================================

    /**
     * PATCH /wit/workItems/{bugId}
     *
     * Creates a "Microsoft.VSTS.Common.TestedBy-Reverse" relation from Bug → Test Case.
     * This makes the Bug appear in the Test Case's "Related Work" tab and
     * vice versa — the Test Case is listed under the Bug's "Tested By" section.
     */
    private void linkBugToTestCase(int bugId, int testCaseId) {
        String testCaseUrl = cfg.orgUrl() + "/_apis/wit/workItems/" + testCaseId;

        List<Map<String, Object>> patch = List.of(Map.of(
                "op",    "add",
                "path",  "/relations/-",
                "value", Map.of(
                        "rel",        "Microsoft.VSTS.Common.TestedBy-Reverse",
                        "url",        testCaseUrl,
                        "attributes", Map.of("comment", "Auto-linked by test failure")
                )
        ));

        Response resp = http.specWit()
                .body(patch)
                .patch("/wit/workItems/{bugId}", bugId);
        http.assertSuccess(resp, "linkBugToTestCase bug=" + bugId + " tc=" + testCaseId);
        log.info("🔗 Bug #{} linked to TC #{} (TestedBy relation)", bugId, testCaseId);
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private String buildReproSteps(BugPayload p) {
        return "<h3>Automated Test Failure</h3>"
                + "<p><b>Test:</b> " + p.getTitle() + "</p>"
                + "<p><b>Environment:</b> " + cfg.env().toUpperCase() + "</p>"
                + "<p><b>Browser:</b> " + cfg.browser() + "</p>"
                + "<p><b>Error:</b></p>"
                + "<pre>" + truncate(p.getErrorMessage(), 2000) + "</pre>"
                + (p.getReproSteps() != null && !p.getReproSteps().isBlank()
                    ? "<hr/><h4>Steps to Reproduce</h4>" + p.getReproSteps() : "");
    }

    private String buildSystemInfo() {
        return "OS: " + System.getProperty("os.name")
                + " | Java: " + System.getProperty("java.version")
                + " | Browser: " + cfg.browser()
                + " | ENV: " + cfg.env().toUpperCase()
                + " | URL: " + cfg.baseUrl();
    }

    private void addPatch(List<Map<String, Object>> list, String field, String value) {
        list.add(Map.of("op", "add", "path", "/fields/" + field, "value", value));
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
