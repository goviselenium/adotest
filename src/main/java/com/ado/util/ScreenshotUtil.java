package com.ado.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

/**
 * ScreenshotUtil — Captures a Base64 screenshot from the active driver.
 * The Base64 string is used both for Extent Reports (inline embed)
 * and for Azure DevOps attachments (stream field).
 */
public class ScreenshotUtil {

    private static final Logger log = LogManager.getLogger(ScreenshotUtil.class);

    private ScreenshotUtil() {}

    public static String captureBase64(WebDriver driver) {
        try {
            if (driver == null) return null;
            return ((TakesScreenshot) driver).getScreenshotAs(OutputType.BASE64);
        } catch (Exception e) {
            log.error("Screenshot capture failed: {}", e.getMessage());
            return null;
        }
    }

    /** Convenience — captures from the ThreadLocal driver */
    public static String capture() {
        return captureBase64(DriverManager.getDriver());
    }
}
