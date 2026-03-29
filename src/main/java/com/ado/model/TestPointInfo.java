package com.ado.model;

import lombok.Builder;
import lombok.Data;

/**
 * Holds all resolved Azure DevOps identifiers for one Test Case.
 *
 * These are populated by AdoQueryService at the start of the run
 * and cached for the duration of the suite.
 *
 *  testCaseId — Work Item ID of the Test Case (e.g. 101)
 *  suiteId    — ID of the Test Suite that contains this Test Case
 *               under the active Test Plan
 *  pointId    — ID of the Test Point (intersection of Test Case +
 *               Test Suite + Test Configuration).
 *               This is what you PATCH to update the outcome in the plan.
 *  runResultId— ID of the Test Run Result record created when the
 *               Test Run starts. Populated after run creation.
 */
@Data
@Builder
public class TestPointInfo {
    private int    testCaseId;
    private int    suiteId;
    private int    pointId;
    private int    runResultId;   // set after run is created
    private String testCaseTitle;
    private String suiteIdName;
}
