package com.ado.tests;

import com.ado.config.AdoConfig;
import com.ado.util.DriverManager;
import com.ado.util.ExtentManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openqa.selenium.WebDriver;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Listeners;

/**
 * BaseTest — Parent for all test classes.
 * Handles driver init/teardown. Listener handles reporting and ADO sync.
 */
@Listeners(com.ado.listener.TestNGListener.class)
public abstract class BaseTest {

    protected static final Logger log = LogManager.getLogger(BaseTest.class);
    protected static final AdoConfig cfg = AdoConfig.get();
    protected WebDriver driver;

    @BeforeMethod(alwaysRun = true)
    public void setUp() {
        DriverManager.init();
        driver = DriverManager.getDriver();
        driver.get(cfg.baseUrl());
        log.info("[{}] Navigated to: {}", cfg.env().toUpperCase(), cfg.baseUrl());
    }

    @AfterMethod(alwaysRun = true)
    public void tearDown() {
        ExtentManager.removeTest();
        DriverManager.quit();
    }
}
