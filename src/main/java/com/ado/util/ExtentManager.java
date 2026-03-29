package com.ado.util;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.reporter.ExtentSparkReporter;
import com.aventstack.extentreports.reporter.configuration.Theme;
import com.ado.config.AdoConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * ExtentManager — Thread-safe Extent Reports singleton.
 */
public class ExtentManager {

    private static final Logger log = LogManager.getLogger(ExtentManager.class);
    private static ExtentReports extent;
    private static final ThreadLocal<ExtentTest> testTL = new ThreadLocal<>();

    private ExtentManager() {}

    public static synchronized ExtentReports getInstance() {
        if (extent == null) {
            String ts   = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
            String path = "reports/ExtentReport_" + ts + ".html";
            new File("reports").mkdirs();

            ExtentSparkReporter spark = new ExtentSparkReporter(path);
            spark.config().setTheme(Theme.DARK);
            spark.config().setDocumentTitle("ADO TestOps Report");
            spark.config().setReportName("Azure DevOps Test Integration");
            spark.config().setEncoding("utf-8");

            extent = new ExtentReports();
            extent.attachReporter(spark);

            AdoConfig cfg = AdoConfig.get();
            extent.setSystemInfo("Environment", cfg.env().toUpperCase());
            extent.setSystemInfo("Browser",     cfg.browser());
            extent.setSystemInfo("Base URL",    cfg.baseUrl());
            extent.setSystemInfo("ADO Plan ID", String.valueOf(cfg.testPlanId()));
            extent.setSystemInfo("OS",          System.getProperty("os.name"));
            log.info("Extent Report initialised: {}", path);
        }
        return extent;
    }

    public static void createTest(String name, String desc) {
        testTL.set(getInstance().createTest(name, desc));
    }

    public static ExtentTest getTest() { return testTL.get(); }
    public static void removeTest()    { testTL.remove(); }

    public static synchronized void flush() {
        if (extent != null) { extent.flush(); log.info("Extent Report saved."); }
    }
}
