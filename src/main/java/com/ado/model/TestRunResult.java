package com.ado.model;

import lombok.Builder;
import lombok.Data;

/**
 * Outcome of a single test method execution.
 * Passed to AdoUpdateService after each test completes.
 */
@Data
@Builder
public class TestRunResult {
    private String testCaseTitle;    // matches @AzureTestCase title
    private int    testCaseId;       // Azure DevOps work item ID
    private String outcome;          // "Passed" | "Failed" | "NotExecuted"
    private String errorMessage;     // null if passed
    private String stackTrace;       // null if passed
    private long   durationMs;
    private String screenshotB64;    // null if passed
    private String expectedResult;   // from @AzureTestCase annotation
    private String bugSeverity;      // from @AzureTestCase annotation
    private String[] bugTags;
}
