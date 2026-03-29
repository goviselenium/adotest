package com.ado.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * @AzureTestCase — links a TestNG test method to an Azure DevOps Test Case.
 *
 * Usage:
 *   @Test(testName = "TC-101 - Login with valid credentials")
 *   @AzureTestCase(
 *       id            = 101,
 *       title         = "Login with valid credentials",
 *       expectedResult = "User is redirected to the dashboard"
 *   )
 *   public void loginTest() { ... }
 *
 * Fields:
 *   id             — Azure DevOps Test Case work-item ID (mandatory)
 *   title          — Test Case title, used for display and run-result matching
 *   expectedResult — Written back to the Test Case's 'Expected Result' field
 *                    in the Test Plan on every execution
 *   bugSeverity    — Severity level to use when auto-logging a bug on failure
 *                    Values: "1 - Critical" | "2 - High" | "3 - Medium" | "4 - Low"
 *   bugTags        — Optional tags to apply to the auto-logged bug work item
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface AzureTestCase {
    int    id();
    String title()          default "";
    String expectedResult() default "";
    String bugSeverity()    default "2 - High";
    String[] bugTags()      default {};
}
