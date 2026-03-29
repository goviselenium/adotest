package com.ado.util;

import com.ado.config.AdoConfig;
import io.github.bonigarcia.wdm.WebDriverManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;

import java.time.Duration;

/**
 * DriverManager — Thread-safe WebDriver lifecycle using ThreadLocal.
 * Supports Chrome, Firefox, Edge with headless mode.
 */
public class DriverManager {

    private static final Logger log = LogManager.getLogger(DriverManager.class);
    private static final ThreadLocal<WebDriver> tl = new ThreadLocal<>();
    private static final AdoConfig cfg = AdoConfig.get();

    private DriverManager() {}

    public static WebDriver getDriver() { return tl.get(); }

    public static void init() {
        String  browser  = cfg.browser().toLowerCase().trim();
        boolean headless = cfg.headless();
        WebDriver driver;

        log.info("Browser: {} | Headless: {}", browser, headless);

        driver = switch (browser) {
            case "firefox" -> {
                WebDriverManager.firefoxdriver().setup();
                FirefoxOptions o = new FirefoxOptions();
                if (headless) o.addArguments("--headless");
                yield new FirefoxDriver(o);
            }
            case "edge" -> {
                WebDriverManager.edgedriver().setup();
                EdgeOptions o = new EdgeOptions();
                if (headless) o.addArguments("--headless");
                yield new EdgeDriver(o);
            }
            default -> {
                WebDriverManager.chromedriver().setup();
                ChromeOptions o = new ChromeOptions();
                if (headless) {
                    o.addArguments("--headless=new", "--no-sandbox", "--disable-dev-shm-usage");
                }
                o.addArguments("--start-maximized", "--disable-notifications");
                yield new ChromeDriver(o);
            }
        };

        driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(cfg.implicitWait()));
        driver.manage().window().maximize();
        tl.set(driver);
        log.info("Driver initialised.");
    }

    public static void quit() {
        WebDriver d = tl.get();
        if (d != null) { d.quit(); tl.remove(); log.info("Driver closed."); }
    }
}
