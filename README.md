# ADO TestOps — Azure DevOps Full Test Integration

A production-ready **Java 11 + Maven + Selenium + TestNG + REST Assured** framework
that auto-syncs every test result directly into Azure DevOps Test Plans —
updating Test Cases, filing Bugs, attaching screenshots — all via the ADO REST API.

---

## Architecture

```
┌──────────────────────────────────────────────────────────────────┐
│                      @AzureTestCase Annotation                   │
│  id, title, expectedResult, bugSeverity, bugTags                 │
└─────────────────────────────┬────────────────────────────────────┘
                              │
┌─────────────────────────────▼────────────────────────────────────┐
│                       TestNGListener                             │
│  onStart  → collectTestCaseIds() → AdoOrchestrator.startRun()   │
│  onPass   → AdoOrchestrator.recordResult("Passed")              │
│  onFail   → screenshot → AdoOrchestrator.recordResult("Failed") │
│  onFinish → ExtentManager.flush() → AdoOrchestrator.complete()  │
└──────────┬────────────────────────────────────────┬─────────────┘
           │                                        │
┌──────────▼────────────────┐          ┌────────────▼──────────────┐
│     AdoQueryService       │          │     AdoUpdateService      │
│                           │          │                           │
│  getAllSuites()            │          │  updateRunResult()        │
│  → GET /testplan/suites   │          │  updateTestPointOutcome() │
│                           │          │  updateExpectedResult()   │
│  getTestPointsForSuite()  │          │  attachScreenshot()       │
│  → GET /testplan/points   │          │  addCommentToTestCase()   │
│                           │          │                           │
│  createRunAndRegister()   │          │  completeRun()            │
│  → POST /test/runs        │          └───────────────────────────┘
│  → GET  /test/runs/results│
│                           │          ┌───────────────────────────┐
│  Cache:                   │          │     AdoBugService         │
│  suiteId + pointId        │          │                           │
│  + runResultId            │          │  createBug()              │
└───────────────────────────┘          │  → POST /wit/workItems/$Bug
                                       │                           │
                                       │  attachScreenshotToBug()  │
                                       │  → POST /wit/attachments  │
                                       │  → PATCH /wit/workItems   │
                                       │                           │
                                       │  linkBugToTestCase()      │
                                       │  → PATCH /wit/workItems   │
                                       └───────────────────────────┘
```

---

## What Happens Per Test

```
Test Executes
     │
     ├── PASS ──────────────────────────────────────────────────────────┐
     │                                                                  │
     │   1. PATCH /test/runs/{runId}/results                           │
     │        outcome=Passed, durationMs, state=Completed              │
     │                                                                  │
     │   2. PATCH /testplan/Plans/{planId}/Suites/{suiteId}/           │
     │           TestPoint/{pointId}                                   │
     │        outcome=passed  ← "Latest Outcome" column turns green    │
     │                                                                  │
     │   3. PATCH /wit/workItems/{testCaseId}                          │
     │        Microsoft.VSTS.Common.ExpectedResult = "..."             │
     │                                                                  │
     └──────────────────────────────────────────────────────────────────┘

     ├── FAIL ──────────────────────────────────────────────────────────┐
     │                                                                  │
     │   1. Capture Base64 screenshot                                  │
     │                                                                  │
     │   2. PATCH /test/runs/{runId}/results                           │
     │        outcome=Failed, errorMessage, durationMs                 │
     │                                                                  │
     │   3. PATCH /testplan/.../TestPoint/{pointId}                    │
     │        outcome=failed  ← "Latest Outcome" column turns red      │
     │                                                                  │
     │   4. PATCH /wit/workItems/{testCaseId}                          │
     │        expectedResult updated                                    │
     │                                                                  │
     │   5. POST /test/runs/{runId}/results/{resultId}/attachments     │
     │        screenshot PNG attached to Run Result                    │
     │                                                                  │
     │   6. POST /wit/workItems/{testCaseId}/comments                  │
     │        Failure message appended to Test Case Discussion          │
     │                                                                  │
     │   7. POST /wit/workItems/$Bug                                   │
     │        New Bug work item created:                               │
     │          Title, ReproSteps, SystemInfo, Severity,               │
     │          AreaPath, IterationPath, AssignedTo, Tags              │
     │                                                                  │
     │   8. POST /wit/attachments → PATCH /wit/workItems/{bugId}       │
     │        Screenshot attached to the Bug                           │
     │                                                                  │
     │   9. PATCH /wit/workItems/{bugId}                               │
     │        "TestedBy" relation created: Bug ↔ Test Case            │
     │                                                                  │
     └──────────────────────────────────────────────────────────────────┘
```

---

## Project Structure

```
ado-testops/
├── .azure/
│   └── azure-pipelines.yml                  # CI/CD pipeline
├── src/
│   ├── main/java/com/ado/
│   │   ├── annotation/
│   │   │   └── AzureTestCase.java           # @AzureTestCase — links test to ADO TC
│   │   ├── client/
│   │   │   └── RestAssuredClient.java       # REST Assured base specs (auth, base URI)
│   │   ├── config/
│   │   │   └── AdoConfig.java               # Config singleton (sys prop → env var → file)
│   │   ├── model/
│   │   │   ├── TestPointInfo.java           # suiteId + pointId + runResultId per TC
│   │   │   ├── TestRunResult.java           # outcome data passed between listener & services
│   │   │   └── BugPayload.java              # Bug work item creation payload
│   │   ├── service/
│   │   │   ├── AdoOrchestrator.java         # Facade — single entry point for listener
│   │   │   ├── AdoQueryService.java         # Resolves Suite ID, Point ID, Run ID
│   │   │   ├── AdoUpdateService.java        # Updates results, test cases, screenshots
│   │   │   └── AdoBugService.java           # Creates Bug work items on failure
│   │   └── util/
│   │       ├── DriverManager.java           # ThreadLocal WebDriver (Chrome/FF/Edge)
│   │       ├── ExtentManager.java           # Extent Reports singleton
│   │       └── ScreenshotUtil.java          # Base64 screenshot capture
│   └── test/
│       ├── java/com/ado/
│       │   ├── listener/
│       │   │   └── TestNGListener.java      # Central TestNG lifecycle listener
│       │   └── tests/
│       │       ├── BaseTest.java            # @BeforeMethod / @AfterMethod
│       │       └── LoginTest.java           # Sample tests with @AzureTestCase
│       └── resources/
│           ├── config.properties            # All configurable defaults
│           └── log4j2.xml                   # Logging configuration
├── testng.xml                               # Suite: Smoke + Regression
└── pom.xml                                  # Dependencies
```

---

## Quick Start

### 1. Prerequisites
- Java 11+, Maven 3.8+, Chrome/Firefox/Edge

### 2. Clone & build
```bash
git clone https://github.com/your-org/ado-testops.git
cd ado-testops
mvn clean install -DskipTests
```

### 3. Configure `src/test/resources/config.properties`
```properties
# Azure DevOps
ado.enabled=true
ado.org.url=https://dev.azure.com/YOUR_ORG
ado.project=YOUR_PROJECT
ado.pat=YOUR_PAT          # Scope: Test Management + Work Items (Read/Write)
ado.test.plan.id=1        # Numeric ID visible in the Test Plan URL

# Bug filing
ado.bug.area.path=YOUR_PROJECT\\QA
ado.bug.iteration.path=YOUR_PROJECT\\Sprint 1
ado.bug.assigned.to=qa-lead@example.com
```

### 4. Annotate your tests
```java
@Test(testName = "TC-101 - Login with valid credentials")
@AzureTestCase(
    id             = 101,
    title          = "TC-101 - Login with valid credentials",
    expectedResult = "User is redirected to the dashboard.",
    bugSeverity    = "1 - Critical",
    bugTags        = { "Login", "Smoke" }
)
public void loginTest() { ... }
```

### 5. Run tests
```bash
# All tests (ADO sync enabled via config.properties)
mvn clean test

# Specific group + environment
mvn clean test -Dgroups=smoke -Denv=staging

# Full CI run with ADO injection
mvn clean test \
  -Dado.enabled=true \
  -Dado.pat=MY_PAT \
  -Dado.test.plan.id=42 \
  -Denv=qa \
  -Dheadless=true
```

---

## Azure DevOps PAT Scopes Required

| Scope | Access |
|-------|--------|
| Test Management | Read & Write |
| Work Items | Read & Write |
| Project and Team | Read |

---

## Azure Pipeline Variable Group: `ado-testops-secrets`

| Variable | Secret? | Description |
|----------|---------|-------------|
| `ADO_PAT` | ✅ | Personal Access Token |
| `ADO_ORG_URL` | No | `https://dev.azure.com/your-org` |
| `ADO_PROJECT` | No | Project name |
| `ADO_TEST_PLAN_ID` | No | Numeric test plan ID |
| `ADO_BUG_AREA_PATH` | No | Area path for filed bugs |
| `ADO_BUG_ITERATION_PATH` | No | Iteration for filed bugs |
| `ADO_BUG_ASSIGNED_TO` | No | Assignee for filed bugs |
| `LOGIN_ADMIN_PASSWORD` | ✅ | Admin password |
| `LOGIN_STANDARD_PASSWORD` | ✅ | Standard user password |
| `LOGIN_READONLY_PASSWORD` | ✅ | ReadOnly user password |

---

## How Suite ID and Point ID Are Resolved

Azure DevOps hierarchy:
```
Test Plan  (ado.test.plan.id)
  └── Test Suite  (suiteId — resolved via API)
        └── Test Point  (pointId — intersection of TC + Suite + Config)
              └── Test Case  (work item id set in @AzureTestCase.id)
```

Resolution happens in `AdoQueryService` via **one API call per test case**:

```
GET /testplan/Plans/{planId}/suites
  → all suiteIds under the plan

GET /testplan/Plans/{planId}/suites/{suiteId}/testpoint
  → all points per suite, each containing:
      point.id       → pointId
      testCase.id    → testCaseId
      testCase.name  → title
```

Both IDs are cached after first resolution — no repeated lookups.

---

## Tech Stack

| Tool | Version | Purpose |
|------|---------|---------|
| Java | 11 | Language |
| Maven | 3.8+ | Build |
| Selenium | 4.18.1 | Browser automation |
| TestNG | 7.9.0 | Test execution & @DataProvider |
| REST Assured | 5.4.0 | Azure DevOps API calls |
| ExtentReports | 5.1.1 | HTML test reports |
| WebDriverManager | 5.7.0 | Auto browser driver |
| Log4j2 | 2.22.1 | Logging |
| Lombok | 1.18.30 | Boilerplate reduction |
| Apache POI | 5.2.5 | Excel data-driven testing |
