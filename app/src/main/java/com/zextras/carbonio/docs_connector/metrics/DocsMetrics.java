// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.docs_connector.metrics;

import com.zextras.carbonio.docs_connector.types.FileType;
import com.zextras.carbonio.docs_connector.types.FileType.GenericFileType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

@Startup
@ApplicationScoped
public class DocsMetrics {

  static final String OPENS = "carbonio.docs.opens";
  static final String CREATIONS = "carbonio.docs.creations";
  static final String SAVES = "carbonio.docs.saves";

  private final Map<GenericFileType, Counter[]> opens = new EnumMap<>(GenericFileType.class);
  private final Map<GenericFileType, Counter[]> creations = new EnumMap<>(GenericFileType.class);
  private final Counter[] saves = new Counter[2];

  @Inject
  public DocsMetrics(MeterRegistry registry) {
    for (GenericFileType type : GenericFileType.values()) {
      String typeLabel = type.name().toLowerCase(Locale.ROOT);
      opens.put(
          type,
          new Counter[] {
            Counter.builder(OPENS)
                .description("Documents opened in the editor, by type and mode")
                .tag("type", typeLabel)
                .tag("mode", "edit")
                .register(registry),
            Counter.builder(OPENS)
                .description("Documents opened in the editor, by type and mode")
                .tag("type", typeLabel)
                .tag("mode", "read_only")
                .register(registry)
          });
      creations.put(
          type,
          new Counter[] {
            Counter.builder(CREATIONS)
                .description("Documents created from a blank template, by type and format")
                .tag("type", typeLabel)
                .tag("format", "odf")
                .register(registry),
            Counter.builder(CREATIONS)
                .description("Documents created from a blank template, by type and format")
                .tag("type", typeLabel)
                .tag("format", "ooxml")
                .register(registry)
          });
    }
    saves[0] =
        Counter.builder(SAVES)
            .description("Saves accepted by Files, by kind")
            .tag("kind", "overwrite")
            .register(registry);
    saves[1] =
        Counter.builder(SAVES)
            .description("Saves accepted by Files, by kind")
            .tag("kind", "version")
            .register(registry);
  }

  public void opened(GenericFileType type, boolean readOnly) {
    opens.get(type)[readOnly ? 1 : 0].increment();
  }

  public void created(FileType fileType) {
    GenericFileType type =
        switch (fileType) {
          case LIBRE_DOCUMENT, MS_DOCUMENT -> GenericFileType.DOCUMENT;
          case LIBRE_PRESENTATION, MS_PRESENTATION -> GenericFileType.PRESENTATION;
          case LIBRE_SPREADSHEET, MS_SPREADSHEET -> GenericFileType.SPREADSHEET;
        };
    boolean ooxml =
        switch (fileType) {
          case MS_DOCUMENT, MS_PRESENTATION, MS_SPREADSHEET -> true;
          case LIBRE_DOCUMENT, LIBRE_PRESENTATION, LIBRE_SPREADSHEET -> false;
        };
    creations.get(type)[ooxml ? 1 : 0].increment();
  }

  public void saved(boolean autosave) {
    saves[autosave ? 0 : 1].increment();
  }
}
