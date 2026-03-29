package com.ado.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

/**
 * AdoConfig — Singleton configuration reader.
 *
 * Resolution order (highest → lowest priority):
 *   1. JVM system property  (-Dado.pat=...)     ← CI/CD pipeline injection
 *   2. Environment variable (ADO_PAT=...)        ← Docker / pipeline env
 *   3. config.properties file                    ← local defaults
 */
public class AdoConfig {

    private static final Logger log = LogManager.getLogger(AdoConfig.class);
    private static AdoConfig instance;
    private final Properties props = new Properties();
    private static final String FILE = "src/test/resources/config.properties";

    private AdoConfig() {
        try (FileInputStream fis = new FileInputStream(FILE)) {
            props.load(fis);
            log.info("Config loaded from: {}", FILE);
        } catch (IOException e) {
            log.warn("config.properties not found — relying on system properties only");
        }
    }

    public static AdoConfig get() {
        if (instance == null) {
            synchronized (AdoConfig.class) {
                if (instance == null) instance = new AdoConfig();
            }
        }
        return instance;
    }

    public String str(String key) {
        String v = System.getProperty(key);
        if (v != null && !v.isBlank()) return v.trim();
        v = System.getenv(key.replace(".", "_").toUpperCase());
        if (v != null && !v.isBlank()) return v.trim();
        return props.getProperty(key, "");
    }

    public String str(String key, String def) {
        String v = str(key);
        return v.isBlank() ? def : v;
    }

    public int intVal(String key, int def) {
        String v = str(key);
        try { return v.isBlank() ? def : Integer.parseInt(v); }
        catch (NumberFormatException e) { return def; }
    }

    public boolean bool(String key, boolean def) {
        String v = str(key);
        return v.isBlank() ? def : Boolean.parseBoolean(v);
    }

    // ── Azure DevOps ──────────────────────────────────────────────────────────
    public String orgUrl()          { return str("ado.org.url"); }
    public String project()         { return str("ado.project"); }
    public String pat()             { return str("ado.pat"); }
    public int    testPlanId()      { return intVal("ado.test.plan.id", 0); }
    public String testRunName()     { return str("ado.test.run.name", "Automated Run"); }
    public boolean adoEnabled()     { return bool("ado.enabled", false); }
    public String bugAreaPath()     { return str("ado.bug.area.path", project()); }
    public String bugIterPath()     { return str("ado.bug.iteration.path", project()); }
    public String bugAssignedTo()   { return str("ado.bug.assigned.to", ""); }

    // ── Selenium ──────────────────────────────────────────────────────────────
    public String browser()         { return str("browser", "chrome"); }
    public boolean headless()       { return bool("headless", false); }
    public String env()             { return str("env", "qa"); }
    public String baseUrl()         {
        // env-specific URL lookup
        String envUrl = str("base.url." + env());
        return envUrl.isBlank() ? str("base.url") : envUrl;
    }

    // ── Waits ─────────────────────────────────────────────────────────────────
    public int implicitWait()       { return intVal("implicit.wait", 10); }
    public int explicitWait()       { return intVal("explicit.wait", 20); }
}
