// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.docs_connector.metrics;

import com.zextras.carbonio.docs_connector.types.FileType;
import com.zextras.carbonio.docs_connector.types.FileType.GenericFileType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class DocsMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final DocsMetrics metrics = new DocsMetrics(registry);

  @Test
  void everySeriesExistsAtZeroFromStartup() {
    Assertions.assertThat(registry.find(DocsMetrics.OPENS).counters()).hasSize(6);
    Assertions.assertThat(registry.find(DocsMetrics.CREATIONS).counters()).hasSize(6);
    Assertions.assertThat(registry.find(DocsMetrics.SAVES).counters()).hasSize(2);
    Assertions.assertThat(registry.getMeters())
        .allSatisfy(m -> Assertions.assertThat(((Counter) m).count()).isZero());
  }

  @Test
  void openIsCountedByTypeAndMode() {
    metrics.opened(GenericFileType.DOCUMENT, false);
    metrics.opened(GenericFileType.DOCUMENT, false);
    metrics.opened(GenericFileType.SPREADSHEET, true);

    Assertions.assertThat(opens("document", "edit")).isEqualTo(2);
    Assertions.assertThat(opens("spreadsheet", "read_only")).isEqualTo(1);
    Assertions.assertThat(opens("document", "read_only")).isZero();
    Assertions.assertThat(opens("presentation", "edit")).isZero();
  }

  @Test
  void creationIsCountedByTypeAndFormat() {
    metrics.created(FileType.LIBRE_DOCUMENT);
    metrics.created(FileType.MS_DOCUMENT);
    metrics.created(FileType.MS_DOCUMENT);
    metrics.created(FileType.LIBRE_PRESENTATION);
    metrics.created(FileType.MS_SPREADSHEET);
    metrics.created(FileType.LIBRE_SPREADSHEET);
    metrics.created(FileType.MS_PRESENTATION);

    Assertions.assertThat(creations("document", "odf")).isEqualTo(1);
    Assertions.assertThat(creations("document", "ooxml")).isEqualTo(2);
    Assertions.assertThat(creations("presentation", "odf")).isEqualTo(1);
    Assertions.assertThat(creations("presentation", "ooxml")).isEqualTo(1);
    Assertions.assertThat(creations("spreadsheet", "odf")).isEqualTo(1);
    Assertions.assertThat(creations("spreadsheet", "ooxml")).isEqualTo(1);
  }

  @Test
  void saveIsCountedByKind() {
    metrics.saved(true);
    metrics.saved(false);
    metrics.saved(false);

    Assertions.assertThat(saves("overwrite")).isEqualTo(1);
    Assertions.assertThat(saves("version")).isEqualTo(2);
  }

  private double opens(String type, String mode) {
    return registry.get(DocsMetrics.OPENS).tag("type", type).tag("mode", mode).counter().count();
  }

  private double creations(String type, String format) {
    return registry
        .get(DocsMetrics.CREATIONS)
        .tag("type", type)
        .tag("format", format)
        .counter()
        .count();
  }

  private double saves(String kind) {
    return registry.get(DocsMetrics.SAVES).tag("kind", kind).counter().count();
  }
}
