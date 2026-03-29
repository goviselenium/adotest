package com.ado.client;

import com.ado.config.AdoConfig;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * RestAssuredClient — Preconfigured REST Assured spec for Azure DevOps REST API.
 *
 * All requests automatically include:
 *   - Basic auth (PAT)
 *   - Content-Type: application/json
 *   - Base URI: https://dev.azure.com/{org}/{project}/_apis
 *
 * Two separate specs are provided:
 *   spec()      — standard API calls (api-version=7.1)
 *   specV5()    — attachment endpoint (api-version=5.0)
 *   specWit()   — Work Items PATCH uses application/json-patch+json
 */
public class RestAssuredClient {

    private static final Logger log = LogManager.getLogger(RestAssuredClient.class);
    private static RestAssuredClient instance;

    private final String baseUri;
    private final String authHeader;
    private static final String API_VER     = "7.1";
    private static final String API_VER_PRE = "7.1-preview.3";
    private static final String API_VER_ATT = "5.0";

    private RestAssuredClient() {
        AdoConfig cfg = AdoConfig.get();
        this.baseUri = cfg.orgUrl() + "/" + cfg.project() + "/_apis";
        String pat   = cfg.pat();
        this.authHeader = "Basic " + Base64.getEncoder()
                .encodeToString((":" + pat).getBytes(StandardCharsets.UTF_8));
        log.info("ADO REST client initialised. Base URI: {}", baseUri);
    }

    public static RestAssuredClient get() {
        if (instance == null) {
            synchronized (RestAssuredClient.class) {
                if (instance == null) instance = new RestAssuredClient();
            }
        }
        return instance;
    }

    // ── Standard JSON spec ────────────────────────────────────────────────────
    public RequestSpecification spec() {
        return RestAssured.given()
                .baseUri(baseUri)
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .queryParam("api-version", API_VER)
                .log().ifValidationFails();
    }

    // ── Attachments spec (api-version 5.0) ───────────────────────────────────
    public RequestSpecification specAttachment() {
        return RestAssured.given()
                .baseUri(baseUri)
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .queryParam("api-version", API_VER_ATT)
                .log().ifValidationFails();
    }

    // ── Work Item PATCH spec (json-patch+json) ────────────────────────────────
    public RequestSpecification specWit() {
        return RestAssured.given()
                .baseUri(baseUri)
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json-patch+json")
                .queryParam("api-version", API_VER)
                .log().ifValidationFails();
    }

    // ── Work Item Comments (preview) ─────────────────────────────────────────
    public RequestSpecification specComments() {
        return RestAssured.given()
                .baseUri(baseUri)
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .queryParam("api-version", API_VER_PRE)
                .log().ifValidationFails();
    }

    // ── Helper: assert response and return it ────────────────────────────────
    public Response assertSuccess(Response response, String context) {
        if (response.statusCode() < 200 || response.statusCode() > 299) {
            log.error("❌ {} failed. HTTP {}: {}", context, response.statusCode(), response.body().asString());
        } else {
            log.info("✅ {} succeeded. HTTP {}", context, response.statusCode());
        }
        return response;
    }
}
