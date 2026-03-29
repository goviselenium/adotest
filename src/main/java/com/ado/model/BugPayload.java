package com.ado.model;

import lombok.Builder;
import lombok.Data;

/**
 * Payload used to create a Bug work item in Azure DevOps Boards
 * when a test fails.
 */
@Data
@Builder
public class BugPayload {
    private String title;
    private String reproSteps;      // HTML — shown in Bug work item body
    private String systemInfo;      // OS, browser, env
    private String errorMessage;    // truncated stack trace
    private String screenshotB64;   // attached to the bug
    private String severity;        // "2 - High"
    private String areaPath;        // e.g. "MyProject\\QA"
    private String iterationPath;   // e.g. "MyProject\\Sprint 1"
    private String assignedTo;      // email or display name
    private String[] tags;
    private int    linkedTestCaseId;// creates a "Tested By" link
}
