package com.ado.tests;

import com.ado.annotation.AzureTestCase;
import org.openqa.selenium.By;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.time.Duration;

/**
 * LoginTest — Sample test class demonstrating @AzureTestCase usage.
 *
 * Each test is linked to an Azure DevOps Test Case by its work item ID.
 * The TestNGListener automatically:
 *   - Updates the Test Point outcome in the Test Plan
 *   - Updates the Expected Result field on the Test Case work item
 *   - Attaches a screenshot to the run result on failure
 *   - Files a Bug work item on failure and links it to the Test Case
 */
public class LoginTest extends BaseTest {

    private static final By USERNAME  = By.id("username");
    private static final By PASSWORD  = By.id("password");
    private static final By LOGIN_BTN = By.id("login-button");
    private static final By DASHBOARD = By.cssSelector(".dashboard-header");
    private static final By ERROR_MSG = By.cssSelector(".error-message");

    // =========================================================================
    // TC-101  Valid login — Admin
    // =========================================================================
    @Test(
        testName    = "TC-101 - Valid Login - Admin user",
        description = "Verify admin can login with valid credentials",
        groups      = { "smoke", "regression" },
        priority    = 1
    )
    @AzureTestCase(
        id             = 101,
        title          = "TC-101 - Valid Login - Admin user",
        expectedResult = "Admin user is redirected to the dashboard after successful login.",
        bugSeverity    = "1 - Critical",
        bugTags        = { "Login", "Smoke" }
    )
    public void validLoginAdmin() {
        String username = cfg.str("login.admin.username");
        String password = cfg.str("login.admin.password");

        log.info("[{}] TC-101 Admin login → {}", cfg.env().toUpperCase(), username);
        performLogin(username, password);
        assertDashboardVisible("Admin login");
    }

    // =========================================================================
    // TC-102  Valid login — Standard user
    // =========================================================================
    @Test(
        testName    = "TC-102 - Valid Login - Standard user",
        description = "Verify standard user can login with valid credentials",
        groups      = { "regression" },
        priority    = 2
    )
    @AzureTestCase(
        id             = 102,
        title          = "TC-102 - Valid Login - Standard user",
        expectedResult = "Standard user is redirected to the dashboard after login.",
        bugSeverity    = "2 - High",
        bugTags        = { "Login" }
    )
    public void validLoginStandard() {
        String username = cfg.str("login.standard.username");
        String password = cfg.str("login.standard.password");

        log.info("[{}] TC-102 Standard login → {}", cfg.env().toUpperCase(), username);
        performLogin(username, password);
        assertDashboardVisible("Standard login");
    }

    // =========================================================================
    // TC-103  Invalid login — wrong password
    // =========================================================================
    @Test(
        testName    = "TC-103 - Invalid Login - Wrong password",
        description = "Verify error message appears when password is incorrect",
        groups      = { "smoke", "regression" },
        priority    = 3
    )
    @AzureTestCase(
        id             = 103,
        title          = "TC-103 - Invalid Login - Wrong password",
        expectedResult = "An error message 'Invalid username or password.' is displayed.",
        bugSeverity    = "2 - High",
        bugTags        = { "Login", "Negative" }
    )
    public void invalidLoginWrongPassword() {
        String username = cfg.str("login.admin.username");
        log.info("[{}] TC-103 Invalid login → {}", cfg.env().toUpperCase(), username);

        performLogin(username, "WrongPassword@999");
        assertErrorMessage("Invalid username or password.");
    }

    // =========================================================================
    // TC-104  Empty credentials
    // =========================================================================
    @Test(
        testName    = "TC-104 - Login with empty credentials",
        description = "Verify validation fires when both fields are empty",
        groups      = { "regression" },
        priority    = 4
    )
    @AzureTestCase(
        id             = 104,
        title          = "TC-104 - Login with empty credentials",
        expectedResult = "A validation error is shown for both username and password fields.",
        bugSeverity    = "3 - Medium",
        bugTags        = { "Login", "Validation" }
    )
    public void emptyCredentials() {
        log.info("[{}] TC-104 Empty credentials", cfg.env().toUpperCase());
        clickElement(LOGIN_BTN);
        assertErrorDisplayed();
    }

    // =========================================================================
    // TC-105  Data-driven login — multiple roles
    // =========================================================================
    @DataProvider(name = "loginRoles")
    public Object[][] loginRoles() {
        return new Object[][]{
            { cfg.str("login.admin.username"),    cfg.str("login.admin.password"),    "Admin"    },
            { cfg.str("login.standard.username"), cfg.str("login.standard.password"), "Standard" },
            { cfg.str("login.readonly.username"), cfg.str("login.readonly.password"), "ReadOnly" }
        };
    }

    @Test(
        testName     = "TC-105 - Data-driven Login - All roles",
        description  = "Verify all user roles can log in on the active environment",
        dataProvider = "loginRoles",
        groups       = { "regression" },
        priority     = 5
    )
    @AzureTestCase(
        id             = 105,
        title          = "TC-105 - Data-driven Login - All roles",
        expectedResult = "All roles (Admin, Standard, ReadOnly) can log in and see the dashboard.",
        bugSeverity    = "2 - High",
        bugTags        = { "Login", "DataDriven" }
    )
    public void loginAllRoles(String username, String password, String role) {
        log.info("[{}] TC-105 Login as {} → {}", cfg.env().toUpperCase(), role, username);
        performLogin(username, password);
        assertDashboardVisible(role + " login");
    }

    // =========================================================================
    // Page interaction helpers
    // =========================================================================

    private void performLogin(String username, String password) {
        WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(20));
        wait.until(ExpectedConditions.visibilityOfElementLocated(USERNAME)).sendKeys(username);
        driver.findElement(PASSWORD).sendKeys(password);
        clickElement(LOGIN_BTN);
    }

    private void clickElement(By locator) {
        new WebDriverWait(driver, Duration.ofSeconds(10))
                .until(ExpectedConditions.elementToBeClickable(locator))
                .click();
    }

    private void assertDashboardVisible(String context) {
        boolean visible = new WebDriverWait(driver, Duration.ofSeconds(15))
                .until(ExpectedConditions.visibilityOfElementLocated(DASHBOARD)) != null;
        Assert.assertTrue(visible,
                "Dashboard not visible after " + context + " [env=" + cfg.env() + "]");
    }

    private void assertErrorMessage(String expected) {
        String actual = new WebDriverWait(driver, Duration.ofSeconds(10))
                .until(ExpectedConditions.visibilityOfElementLocated(ERROR_MSG))
                .getText();
        Assert.assertEquals(actual, expected, "Error message mismatch");
    }

    private void assertErrorDisplayed() {
        boolean shown = new WebDriverWait(driver, Duration.ofSeconds(10))
                .until(ExpectedConditions.visibilityOfElementLocated(ERROR_MSG)) != null;
        Assert.assertTrue(shown, "Validation error should be displayed");
    }
}
