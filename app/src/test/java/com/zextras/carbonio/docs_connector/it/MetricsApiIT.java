// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.docs_connector.it;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class MetricsApiIT extends AbstractDocsConnectorCeIT {

  private static final Pattern SAMPLE =
      Pattern.compile(
          "^([a-zA-Z_:][a-zA-Z0-9_:]*)(\\{((?:[^}\"]|\"[^\"]*\")*)\\})? (\\S+)$",
          Pattern.MULTILINE);
  private static final Pattern LABEL = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"([^\"]*)\"");

  private static final String UNEXPECTED = "carbonio_unexpected_exceptions_total";

  @Test
  void scrapeExposesTheDocsContractWithTheServiceTag() {
    String body = scrape();

    assertThat(body).contains("service=\"carbonio-docs-connector\"");
    for (String type : new String[] {"document", "spreadsheet", "presentation"}) {
      for (String mode : new String[] {"edit", "read_only"}) {
        assertThat(value(body, "carbonio_docs_opens_total", "type", type, "mode", mode))
            .isNotNull();
      }
      for (String format : new String[] {"odf", "ooxml"}) {
        assertThat(value(body, "carbonio_docs_creations_total", "type", type, "format", format))
            .isNotNull();
      }
    }
    assertThat(value(body, "carbonio_docs_saves_total", "kind", "overwrite")).isNotNull();
    assertThat(value(body, "carbonio_docs_saves_total", "kind", "version")).isNotNull();
    assertThat(body).doesNotContain("carbonio_usage_docs_");
  }

  @Test
  void countersFollowARealCreateOpenAndSave() throws Exception {
    String before = scrape();

    given()
        .contentType(ContentType.JSON)
        .cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN)
        .body(
            "{\"filename\":\"Metrics\",\"destinationFolderId\":\"LOCAL_ROOT\","
                + "\"type\":\"MS_SPREADSHEET\"}")
        .post("/files/create")
        .then()
        .statusCode(200);
    given()
        .contentType(ContentType.JSON)
        .cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN)
        .body(
            "{\"filename\":\"Metrics\",\"destinationFolderId\":\"no-such-folder\","
                + "\"type\":\"LIBRE_DOCUMENT\"}")
        .post("/files/create")
        .then()
        .statusCode(404);

    String nodeId =
        CeStackTestResource.rawUploadToFiles(
            CeStackTestResource.AUTH_TOKEN,
            "LOCAL_ROOT",
            "metrics.odt",
            "application/vnd.oasis.opendocument.text",
            "metrics-content".getBytes(StandardCharsets.UTF_8));

    String openUrl = open(nodeId, null);
    assertThat(openUrl).doesNotContain("permission=readonly");
    String readOnlyUrl = open(nodeId, 1);
    assertThat(readOnlyUrl).contains("permission=readonly");
    given()
        .cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN)
        .get("/files/open/58032253-ed56-4eca-9017-3ae26cc2d9f1")
        .then()
        .statusCode(404);

    String token = extractAccessToken(openUrl);
    save(nodeId, token, true);
    save(nodeId, token, true);
    save(nodeId, token, false);

    String after = scrape();
    assertThat(
            delta(
                before,
                after,
                "carbonio_docs_creations_total",
                "type",
                "spreadsheet",
                "format",
                "ooxml"))
        .isEqualTo(1);
    assertThat(
            delta(
                before,
                after,
                "carbonio_docs_creations_total",
                "type",
                "document",
                "format",
                "odf"))
        .isZero();
    assertThat(
            delta(before, after, "carbonio_docs_opens_total", "type", "document", "mode", "edit"))
        .isEqualTo(1);
    assertThat(
            delta(
                before,
                after,
                "carbonio_docs_opens_total",
                "type",
                "document",
                "mode",
                "read_only"))
        .isEqualTo(1);
    assertThat(delta(before, after, "carbonio_docs_saves_total", "kind", "overwrite")).isEqualTo(2);
    assertThat(delta(before, after, "carbonio_docs_saves_total", "kind", "version")).isEqualTo(1);
  }

  @Test
  void anUnexpectedExceptionAnswers500AndIsCountedWithItsRoute() throws Exception {
    String nodeId =
        CeStackTestResource.rawUploadToFiles(
            CeStackTestResource.AUTH_TOKEN,
            "LOCAL_ROOT",
            "boom.odt",
            "application/vnd.oasis.opendocument.text",
            "boom-content".getBytes(StandardCharsets.UTF_8));
    String token = extractAccessToken(open(nodeId, null));
    String before = scrape();

    HttpResponse<String> response =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build()
            .send(
                HttpRequest.newBuilder()
                    .uri(
                        URI.create(
                            RestAssured.baseURI
                                + ":"
                                + RestAssured.port
                                + "/wopi/"
                                + nodeId
                                + "/contents?access_token="
                                + token))
                    .header("Content-Type", "application/octet-stream")
                    .POST(
                        HttpRequest.BodyPublishers.ofInputStream(
                            () -> new ByteArrayInputStream("chunked".getBytes())))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(500);
    String after = scrape();
    assertThat(
            delta(
                before,
                after,
                UNEXPECTED,
                "api",
                "rest",
                "call",
                "POST /wopi/{nodeId}/contents",
                "exception",
                "NullPointerException"))
        .isEqualTo(1);
    assertThat(delta(before, after, "carbonio_docs_saves_total", "kind", "version")).isZero();
  }

  @Test
  void clientErrorsKeepTheirStatusAndAreNotCounted() {
    String before = scrape();

    given().get("/no/such/route").then().statusCode(404);
    given()
        .cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN)
        .get("/files/open/not-a-uuid")
        .then()
        .statusCode(404);
    given()
        .contentType(ContentType.JSON)
        .cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN)
        .body("{not json")
        .post("/files/create")
        .then()
        .statusCode(400);
    given().delete("/files/create").then().statusCode(405);

    String after = scrape();
    assertThat(sumOf(after, UNEXPECTED)).isEqualTo(sumOf(before, UNEXPECTED));
  }

  private static String open(String nodeId, Integer version) throws Exception {
    var request = given().cookie("ZM_AUTH_TOKEN", CeStackTestResource.AUTH_TOKEN);
    if (version != null) {
      request = request.queryParam("version", version);
    }
    String body = request.get("/files/open/" + nodeId).then().statusCode(200).extract().asString();
    return new ObjectMapper().readTree(body).get("fileOpenUrl").asText();
  }

  private static void save(String nodeId, String token, boolean autosave) {
    given()
        .contentType(ContentType.BINARY)
        .header("X-COOL-WOPI-IsAutosave", String.valueOf(autosave))
        .queryParam("access_token", token)
        .body("saved".getBytes(StandardCharsets.UTF_8))
        .post("/wopi/" + nodeId + "/contents")
        .then()
        .statusCode(200);
  }

  private static String extractAccessToken(String url) {
    String marker = "access_token=";
    int start = url.indexOf(marker) + marker.length();
    int end = url.indexOf('&', start);
    return end > 0 ? url.substring(start, end) : url.substring(start);
  }

  private static String scrape() {
    return given()
        .header("Accept", "text/plain;version=0.0.4")
        .get("/internal/metrics")
        .then()
        .statusCode(200)
        .extract()
        .asString();
  }

  private static double delta(String before, String after, String name, String... labels) {
    Double b = value(before, name, labels);
    Double a = value(after, name, labels);
    assertThat(a).as("series %s %s after", name, String.join(",", labels)).isNotNull();
    return a - (b == null ? 0 : b);
  }

  private static double sumOf(String body, String name) {
    double sum = 0;
    Matcher sample = SAMPLE.matcher(body);
    while (sample.find()) {
      if (sample.group(1).equals(name)) {
        sum += Double.parseDouble(sample.group(4));
      }
    }
    return sum;
  }

  private static Double value(String body, String name, String... labels) {
    Matcher sample = SAMPLE.matcher(body);
    while (sample.find()) {
      if (!sample.group(1).equals(name)) {
        continue;
      }
      Map<String, String> found = new HashMap<>();
      if (sample.group(3) != null) {
        Matcher label = LABEL.matcher(sample.group(3));
        while (label.find()) {
          found.put(label.group(1), label.group(2));
        }
      }
      boolean matches = true;
      for (int i = 0; i < labels.length; i += 2) {
        matches &= labels[i + 1].equals(found.get(labels[i]));
      }
      if (matches) {
        return Double.valueOf(sample.group(4));
      }
    }
    return null;
  }
}
