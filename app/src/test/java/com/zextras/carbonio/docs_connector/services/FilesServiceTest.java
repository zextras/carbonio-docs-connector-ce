// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.docs_connector.services;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.docs_connector.cluster.DocsEditorInstanceSelector;
import com.zextras.carbonio.docs_connector.config.DocsConnectorServiceConfig;
import com.zextras.carbonio.docs_connector.dal.dao.OpenDocumentToken;
import com.zextras.carbonio.docs_connector.dal.repositories.interfaces.OpenDocumentTokenRepository;
import com.zextras.carbonio.docs_connector.exceptions.AccountOverQuotaException;
import com.zextras.carbonio.docs_connector.exceptions.FileSizeTooLargeException;
import com.zextras.carbonio.docs_connector.exceptions.ServiceDependencyException;
import com.zextras.carbonio.docs_connector.metrics.DocsMetrics;
import com.zextras.carbonio.docs_connector.types.CreatedFile;
import com.zextras.carbonio.docs_connector.types.FileType;
import com.zextras.carbonio.docs_connector.types.InsertFile;
import com.zextras.carbonio.files.sdk.FilesInternalClient;
import com.zextras.carbonio.files.sdk.FilesInternalClientException;
import com.zextras.carbonio.files.sdk.rest.model.InternalNodeDto;
import com.zextras.carbonio.files.sdk.rest.model.OwnerDto;
import com.zextras.carbonio.files.sdk.rest.model.PermissionsDto;
import com.zextras.carbonio.quarkus.extensions.bootstrap.ApplicationConfigService;
import com.zextras.carbonio.quarkus.extensions.bootstrap.NetworkingConfigService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link FilesService}. All dependencies are mocked — no CDI container. */
class FilesServiceTest {

  private OpenDocumentTokenRepository tokenRepository;
  private ApplicationConfigService applicationConfig;
  private NetworkingConfigService networkingConfig;
  private FilesInternalClient filesClient;
  private QuotaChecker quotaChecker;
  private DocsEditorInstanceSelector instanceSelector;
  private FilesService filesService;
  private SimpleMeterRegistry registry;

  private static final String NODE_ID = "58032253-ed56-4eca-9017-3ae26cc2d9f1";
  private static final String REQUESTER_ID = "9e2cffc4-5860-4095-aedb-7b48d6ff889a";
  private static final String COOKIE = "ZM_AUTH_TOKEN=test-token";

  private InternalNodeDto buildNodeDto(
      String nodeId,
      String ownerId,
      String name,
      String ext,
      String mimeType,
      long size,
      boolean canWriteFile) {
    return new InternalNodeDto()
        .id(nodeId)
        .name(name)
        .extension(ext)
        .mimeType(mimeType)
        .size(size)
        .version(1)
        .updatedAt(1000L)
        .owner(new OwnerDto().id(ownerId))
        .permissions(new PermissionsDto().canWriteFile(canWriteFile));
  }

  @BeforeEach
  void setUp() {
    tokenRepository = mock(OpenDocumentTokenRepository.class);
    applicationConfig = mock(ApplicationConfigService.class);
    networkingConfig = mock(NetworkingConfigService.class);
    filesClient = mock(FilesInternalClient.class);
    quotaChecker = mock(QuotaChecker.class);
    instanceSelector = mock(DocsEditorInstanceSelector.class);

    // Defaults: use defaults for wopi host/port, use default max sizes
    when(applicationConfig.get(
            DocsConnectorServiceConfig.ApplicationConfig.MAX_FILE_SIZE_MB_DOCUMENT))
        .thenReturn(Optional.of("50"));
    when(applicationConfig.get(
            DocsConnectorServiceConfig.ApplicationConfig.MAX_FILE_SIZE_MB_PRESENTATION))
        .thenReturn(Optional.of("100"));
    when(applicationConfig.get(
            DocsConnectorServiceConfig.ApplicationConfig.MAX_FILE_SIZE_MB_SPREADSHEET))
        .thenReturn(Optional.of("10"));
    when(networkingConfig.get(DocsConnectorServiceConfig.NetworkingConfig.WOPI_HOST))
        .thenReturn(Optional.of("127.78.0.12"));
    when(networkingConfig.get(DocsConnectorServiceConfig.NetworkingConfig.WOPI_PORT))
        .thenReturn(Optional.of("20000"));
    when(quotaChecker.isOverQuota(anyString(), anyString())).thenReturn(false);
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());

    registry = new SimpleMeterRegistry();
    filesService =
        new FilesService(
            tokenRepository,
            applicationConfig,
            networkingConfig,
            filesClient,
            quotaChecker,
            instanceSelector,
            new DocsMetrics(registry));
  }

  @Test
  @DisplayName(
      "openFile should return a URL containing docs editor path when node is valid and within size"
          + " limit")
  void givenAValidNodeWithinSizeLimitOpenFileShouldReturnDocsEditorUrl()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given
    long fileSizeBytes = 10 * 1024 * 1024L; // 10 MB, under 50 MB limit
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "test-doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(UUID.fromString(NODE_ID), REQUESTER_ID, COOKIE))
        .thenReturn(token);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    // Then
    Assertions.assertThat(url).contains("services/docs/editor/browser/dist/cool.html");
    Assertions.assertThat(url).contains("access_token=");
    Assertions.assertThat(url).contains("WOPISrc");
    Assertions.assertThat(url).contains(NODE_ID);
  }

  @Test
  @DisplayName(
      "openFile should throw FileSizeTooLargeException when node size exceeds document limit")
  void givenANodeExceedingDocumentSizeLimitOpenFileShouldThrowFileSizeTooLargeException() {
    // Given — 51 MB, exceeds 50 MB limit
    long oversizedBytes = 51L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "test-doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                oversizedBytes,
                true));

    // When / Then
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(FileSizeTooLargeException.class);
  }

  @Test
  @DisplayName("openFile should throw ServiceDependencyException when files client fails")
  void givenFilesClientFailureOpenFileShouldThrowServiceDependencyException() {
    // Given
    when(filesClient.getNode(anyString(), anyString()))
        .thenThrow(new FilesInternalClientException("Network error", -1, new RuntimeException()));

    // When / Then
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(ServiceDependencyException.class);
  }

  @Test
  @DisplayName(
      "openFile should throw NoSuchElementException when files reports the node does not exist")
  void givenNodeNotFoundOpenFileShouldThrowNoSuchElement() {
    // Given -- HTTP 404 from getNode means the node does not exist or is inaccessible.
    when(filesClient.getNode(anyString(), anyString()))
        .thenThrow(new FilesInternalClientException("not found", 404, new RuntimeException()));

    // When / Then
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(java.util.NoSuchElementException.class);
  }

  @Test
  @DisplayName("openFile with redirect=true should include public_url with redirect=true parameter")
  void givenOpenFileRequestTheUrlShouldIncludePublicUrlWithRedirectParam()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given
    long fileSizeBytes = 5 * 1024 * 1024L;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    // Then
    Assertions.assertThat(url).contains("public_url=");
    Assertions.assertThat(url).contains("redirect%3Dtrue");
  }

  @Test
  @DisplayName("openFile with version parameter should add permission=readonly to URL")
  void givenAVersionParameterOpenFileShouldAddReadonlyPermission()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given -- a specific version is requested, so openFile must use the version-aware getNode
    long fileSizeBytes = 5 * 1024 * 1024L;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID), eq(2)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(2), Optional.empty());

    // Then — when a specific version is requested, the file is opened read-only
    Assertions.assertThat(url).contains("permission=readonly");
  }

  @Test
  @DisplayName("openFile with can_write_file=false should add permission=readonly to URL")
  void givenANodeWithoutWritePermissionOpenFileShouldAddReadonlyPermission()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given
    long fileSizeBytes = 5 * 1024 * 1024L;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                false)); // no write permission

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    // Then
    Assertions.assertThat(url).contains("permission=readonly");
  }

  @Test
  @DisplayName("uploadTemplate should return empty Optional when FilesClient upload fails")
  void givenFilesClientUploadFailureUploadTemplateShouldReturnEmpty()
      throws AccountOverQuotaException {
    // Given
    InsertFile insertFile = new InsertFile();
    insertFile.setType(FileType.LIBRE_DOCUMENT);
    insertFile.setFilename("New Doc");
    insertFile.setDestinationFolderId("LOCAL_ROOT");

    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenThrow(new FilesInternalClientException("upload failed", 500, new RuntimeException()));

    // When
    Optional<CreatedFile> result = filesService.uploadTemplate(REQUESTER_ID, insertFile);

    // Then — template exists for LIBRE_DOCUMENT, upload is attempted, failure → empty
    Assertions.assertThat(result).isEmpty();
  }

  @Test
  @DisplayName(
      "uploadTemplate should return a CreatedFile with the node id when FilesClient upload"
          + " succeeds")
  void givenSuccessfulUploadUploadTemplateShouldReturnCreatedFile()
      throws AccountOverQuotaException {
    // Given
    InsertFile insertFile = new InsertFile();
    insertFile.setType(FileType.LIBRE_SPREADSHEET);
    insertFile.setFilename("New Spreadsheet");
    insertFile.setDestinationFolderId("LOCAL_ROOT");

    String expectedNodeId = "11111111-1111-1111-1111-111111111111";

    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenReturn(expectedNodeId);

    // When
    Optional<CreatedFile> result = filesService.uploadTemplate(REQUESTER_ID, insertFile);

    // Then
    Assertions.assertThat(result).isPresent();
    Assertions.assertThat(result.get().getNodeId().toString()).isEqualTo(expectedNodeId);
  }

  @Test
  @DisplayName("openFile with spreadsheet MIME type should apply the 10 MB limit")
  void givenSpreadsheetMimeTypeOpenFileShouldApply10MbLimit() {
    // Given — exactly at the limit: 10 MB is not strictly greater than 10 MB
    long exactLimitBytes = 10L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "budget",
                "ods",
                "application/vnd.oasis.opendocument.spreadsheet",
                exactLimitBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // When — should NOT throw because size == limit (not strictly greater)
    Assertions.assertThatCode(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName(
      "openFile with spreadsheet MIME type exceeding 10 MB should throw FileSizeTooLargeException")
  void givenSpreadsheetExceeding10MbOpenFileShouldThrowFileSizeTooLargeException() {
    // Given — 1 byte over the limit
    long oversizedBytes = 10L * 1024 * 1024 + 1;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "budget",
                "ods",
                "application/vnd.oasis.opendocument.spreadsheet",
                oversizedBytes,
                true));

    // When / Then
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(
            com.zextras.carbonio.docs_connector.exceptions.FileSizeTooLargeException.class)
        .satisfies(
            e ->
                Assertions.assertThat(
                        ((com.zextras.carbonio.docs_connector.exceptions.FileSizeTooLargeException)
                                e)
                            .getMaxSizeLimitInMB())
                    .isEqualTo(10L));
  }

  @Test
  @DisplayName(
      "openFile with presentation MIME type exceeding 100 MB should throw"
          + " FileSizeTooLargeException")
  void givenPresentationExceeding100MbOpenFileShouldThrowFileSizeTooLargeException() {
    // Given — 101 MB
    long oversizedBytes = 101L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "slides",
                "odp",
                "application/vnd.oasis.opendocument.presentation",
                oversizedBytes,
                true));

    // When / Then
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(
            com.zextras.carbonio.docs_connector.exceptions.FileSizeTooLargeException.class)
        .satisfies(
            e ->
                Assertions.assertThat(
                        ((com.zextras.carbonio.docs_connector.exceptions.FileSizeTooLargeException)
                                e)
                            .getMaxSizeLimitInMB())
                    .isEqualTo(100L));
  }

  @Test
  @DisplayName(
      "openFile when applicationConfig returns empty for max-file-size key should throw (no"
          + " hardcoded fallback)")
  void givenEmptyMaxFileSizeConfigOpenFileShouldThrow() {
    // Given — override config to return empty (simulate broken extension)
    when(applicationConfig.get(
            DocsConnectorServiceConfig.ApplicationConfig.MAX_FILE_SIZE_MB_DOCUMENT))
        .thenReturn(Optional.empty());

    long fileSizeBytes = 40L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    // When/Then — should fail loudly instead of silently using a hardcoded default
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(java.util.NoSuchElementException.class);
  }

  @Test
  @DisplayName(
      "openFile with both version and offsetFromUtc should include version in wopi endpoint query"
          + " string")
  void givenVersionAndOffsetFromUtcOpenFileShouldIncludeVersionInWopiSrc()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given -- a specific version is requested, so openFile must use the version-aware getNode
    long fileSizeBytes = 5L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID), eq(3)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(3), Optional.of(60));

    // Then — version param in WOPISrc and also in public_url
    Assertions.assertThat(url).contains("version%3D3"); // URL-encoded version=3 in WOPISrc
    Assertions.assertThat(url).contains("permission=readonly"); // version requested → read-only
  }

  @Test
  @DisplayName("uploadTemplate for LIBRE_PRESENTATION type should return a CreatedFile on success")
  void givenLibrePresentationTypeUploadTemplateShouldReturnCreatedFile()
      throws AccountOverQuotaException {
    // Given
    InsertFile insertFile = new InsertFile();
    insertFile.setType(FileType.LIBRE_PRESENTATION);
    insertFile.setFilename("New Presentation");
    insertFile.setDestinationFolderId("LOCAL_ROOT");

    String expectedNodeId = "22222222-2222-2222-2222-222222222222";

    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenReturn(expectedNodeId);

    // When
    Optional<CreatedFile> result = filesService.uploadTemplate(REQUESTER_ID, insertFile);

    // Then
    Assertions.assertThat(result).isPresent();
    Assertions.assertThat(result.get().getNodeId().toString()).isEqualTo(expectedNodeId);
  }

  // ----- Over-quota behavior tests (task 5 — TDD additions) -----

  @Test
  @DisplayName("uploadTemplate should throw AccountOverQuotaException when FilesClient throws 422")
  void givenAccountInOverQuotaUploadTemplateShouldThrowAccountOverQuotaException() {
    // Given
    InsertFile insertFile = new InsertFile();
    insertFile.setType(FileType.LIBRE_DOCUMENT);
    insertFile.setFilename("New Doc");
    insertFile.setDestinationFolderId("LOCAL_ROOT");

    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenThrow(
            new FilesInternalClientException("account is over quota", 422, new RuntimeException()));

    // When / Then
    Assertions.assertThatThrownBy(() -> filesService.uploadTemplate(REQUESTER_ID, insertFile))
        .isInstanceOf(AccountOverQuotaException.class);
  }

  @Test
  @DisplayName(
      "openFile when quotaChecker reports over-quota should add permission=readonly to URL")
  void givenOverQuotaAccountOpenFileShouldAddReadonlyPermission()
      throws ServiceDependencyException, FileSizeTooLargeException {
    // Given
    long fileSizeBytes = 5L * 1024 * 1024;
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                fileSizeBytes,
                true));

    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);

    // Override default: account is over quota
    when(quotaChecker.isOverQuota(anyString(), anyString())).thenReturn(true);

    // When
    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    // Then — over-quota forces read-only even if node allows writes
    Assertions.assertThat(url).contains("permission=readonly");
  }

  // ----- WOPISrc exact query-string tests -----

  /** Decodes the WOPISrc parameter value from the cool.html URL. */
  private static String extractDecodedWopiSrc(String url) {
    String prefix = "WOPISrc=";
    int start = url.indexOf(prefix);
    if (start < 0) {
      throw new AssertionError("WOPISrc not found in URL: " + url);
    }
    int valueStart = start + prefix.length();
    int end = url.indexOf("&", valueStart);
    String encoded = end > 0 ? url.substring(valueStart, end) : url.substring(valueStart);
    return java.net.URLDecoder.decode(encoded, java.nio.charset.StandardCharsets.UTF_8);
  }

  private OpenDocumentToken stubValidNode(long fileSizeBytes) {
    InternalNodeDto node =
        buildNodeDto(
            NODE_ID,
            REQUESTER_ID,
            "doc",
            "odt",
            "application/vnd.oasis.opendocument.text",
            fileSizeBytes,
            true);
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID))).thenReturn(node);
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID), anyInt())).thenReturn(node);
    OpenDocumentToken token =
        new OpenDocumentToken(
            UUID.randomUUID(),
            UUID.fromString(NODE_ID),
            REQUESTER_ID,
            COOKIE,
            Instant.now().plusSeconds(43200));
    when(tokenRepository.createToken(any(), anyString(), anyString())).thenReturn(token);
    return token;
  }

  private static final UUID INSTANCE_ID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
  private static final String WOPI_BASE = "http://127.78.0.12:20000/wopi/" + NODE_ID;

  @Test
  @DisplayName(
      "WOPISrc: Advanced, no version, no offset → ends with ?service_id=<id>, no trailing &")
  void wopiSrc_advancedNoVersionNoOffset_exactServiceId()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE + "?service_id=" + INSTANCE_ID);
  }

  @Test
  @DisplayName(
      "WOPISrc: Advanced, version present, no offset → ?version=V&service_id=<id>, no trailing & or"
          + " &&")
  void wopiSrc_advancedVersionNoOffset_exactVersionAndServiceId()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(3), Optional.empty());

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE + "?version=3&service_id=" + INSTANCE_ID);
  }

  @Test
  @DisplayName("WOPISrc: CE (no instance), version present → ?version=V, no trailing &")
  void wopiSrc_ceVersionNoInstance_exactVersion()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(2), Optional.empty());

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE + "?version=2");
  }

  @Test
  @DisplayName("WOPISrc: CE (no instance), no version, no offset → bare path, no query string")
  void wopiSrc_ceNoVersionNoInstance_noQueryString()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE);
  }

  @Test
  @DisplayName("WOPISrc: Advanced, version + offset → ?version=V&service_id=<id>&offset_from_utc=O")
  void wopiSrc_advancedVersionAndOffset_exactAllParams()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(5), Optional.of(60));

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc)
        .isEqualTo(WOPI_BASE + "?version=5&service_id=" + INSTANCE_ID + "&offset_from_utc=60");
  }

  @Test
  @DisplayName("WOPISrc: Advanced, no version, offset present → ?service_id=<id>&offset_from_utc=O")
  void wopiSrc_advancedNoVersionWithOffset_exactServiceIdAndOffset()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.of(120));

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc)
        .isEqualTo(WOPI_BASE + "?service_id=" + INSTANCE_ID + "&offset_from_utc=120");
  }

  @Test
  @DisplayName("WOPISrc: CE (no instance), no version, offset present → ?offset_from_utc=O")
  void wopiSrc_ceNoVersionWithOffset_exactOffset()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.of(180));

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE + "?offset_from_utc=180");
  }

  @Test
  @DisplayName("WOPISrc: CE (no instance), version + offset → ?version=V&offset_from_utc=O")
  void wopiSrc_ceVersionAndOffset_exactVersionAndOffset()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(7), Optional.of(240));

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc).isEqualTo(WOPI_BASE + "?version=7&offset_from_utc=240");
  }

  @Test
  @DisplayName(
      "openFile when selectInstance returns a UUID should embed service_id in both WOPISrc and"
          + " cool.html URL")
  void givenSelectedInstanceOpenFileShouldEmbedServiceIdInWopiSrcAndCoolHtml()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    String wopiSrc = extractDecodedWopiSrc(url);
    Assertions.assertThat(wopiSrc)
        .as("service_id must be present inside the decoded WOPISrc URL")
        .contains("service_id=" + INSTANCE_ID);

    // service_id must also appear at the top-level cool.html URL (outside WOPISrc)
    String wopiSrcPrefix = "WOPISrc=";
    int wopiSrcStart = url.indexOf(wopiSrcPrefix);
    int valueStart = wopiSrcStart + wopiSrcPrefix.length();
    int end = url.indexOf("&", valueStart);
    String encoded = end > 0 ? url.substring(valueStart, end) : url.substring(valueStart);
    String afterWopiSrc = url.substring(valueStart + encoded.length());
    Assertions.assertThat(afterWopiSrc)
        .as("service_id must appear in cool.html parameters after WOPISrc")
        .contains("service_id=" + INSTANCE_ID);
  }

  @Test
  @DisplayName(
      "openFile with version AND instance should produce version=V&service_id=ID (single &, correct"
          + " order) in WOPISrc")
  void givenVersionAndSelectedInstanceOpenFileShouldProduceSingleAmpersandInWopiSrc()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.of(INSTANCE_ID));
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(3), Optional.empty());

    String wopiSrcDecoded = extractDecodedWopiSrc(url);

    Assertions.assertThat(wopiSrcDecoded)
        .isEqualTo(WOPI_BASE + "?version=3&service_id=" + INSTANCE_ID);
    Assertions.assertThat(wopiSrcDecoded)
        .as("WOPISrc must not contain double ampersand (&&)")
        .doesNotContain("&&");
  }

  @Test
  @DisplayName("openFile when selectInstance returns empty should NOT embed service_id in WOPISrc")
  void givenNoSelectedInstanceOpenFileShouldNotEmbedServiceIdInWopiSrc()
      throws ServiceDependencyException, FileSizeTooLargeException {
    when(instanceSelector.selectInstance(any())).thenReturn(Optional.empty());
    stubValidNode(5L * 1024 * 1024);

    String url =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    Assertions.assertThat(url).doesNotContain("service_id");
  }

  private double counter(String name, String... tags) {
    return registry.get(name).tags(tags).counter().count();
  }

  private double total(String name) {
    return registry.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
  }

  private void stubOpenableNode(String mimeType, boolean canWrite) {
    when(filesClient.getNode(anyString(), anyString()))
        .thenReturn(buildNodeDto(NODE_ID, REQUESTER_ID, "doc", "odt", mimeType, 1024L, canWrite));
    when(tokenRepository.createToken(any(), anyString(), anyString()))
        .thenReturn(
            new OpenDocumentToken(
                UUID.randomUUID(),
                UUID.fromString(NODE_ID),
                REQUESTER_ID,
                COOKIE,
                Instant.now().plusSeconds(43200)));
  }

  @Test
  @DisplayName("openFile counts an editable open by the type of the node")
  void givenWritableSpreadsheetOpenFileShouldCountEditSpreadsheet() throws Exception {
    stubOpenableNode("application/vnd.oasis.opendocument.spreadsheet", true);

    filesService.openFile(
        REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    Assertions.assertThat(counter("carbonio.docs.opens", "type", "spreadsheet", "mode", "edit"))
        .isEqualTo(1);
    Assertions.assertThat(total("carbonio.docs.opens")).isEqualTo(1);
  }

  @Test
  @DisplayName("openFile counts read_only exactly when permission=readonly is in the URL")
  void givenReadOnlyReasonsOpenFileShouldCountReadOnlyOnlyWhenUrlSaysSo() throws Exception {
    stubOpenableNode("application/vnd.oasis.opendocument.text", false);
    String noWrite =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    stubOpenableNode("application/vnd.oasis.opendocument.text", true);
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID), eq(3)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                1024L,
                true));
    String version =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.of(3), Optional.empty());

    when(quotaChecker.isOverQuota(anyString(), anyString())).thenReturn(true);
    String overQuota =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    when(quotaChecker.isOverQuota(anyString(), anyString())).thenReturn(false);
    String editable =
        filesService.openFile(
            REQUESTER_ID, Locale.ENGLISH, COOKIE, NODE_ID, Optional.empty(), Optional.empty());

    Assertions.assertThat(noWrite + version + overQuota).contains("permission=readonly");
    Assertions.assertThat(editable).doesNotContain("permission=readonly");
    Assertions.assertThat(counter("carbonio.docs.opens", "type", "document", "mode", "read_only"))
        .isEqualTo(3);
    Assertions.assertThat(counter("carbonio.docs.opens", "type", "document", "mode", "edit"))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("openFile does not count a file that is too large, not found or unavailable")
  void givenOpenFileFailuresNothingShouldBeCounted() {
    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenReturn(
            buildNodeDto(
                NODE_ID,
                REQUESTER_ID,
                "doc",
                "odt",
                "application/vnd.oasis.opendocument.text",
                51L * 1024 * 1024,
                true));
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(FileSizeTooLargeException.class);

    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenThrow(new FilesInternalClientException("missing", 404, new RuntimeException()));
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(java.util.NoSuchElementException.class);

    when(filesClient.getNode(eq(REQUESTER_ID), eq(NODE_ID)))
        .thenThrow(new FilesInternalClientException("down", 500, new RuntimeException()));
    Assertions.assertThatThrownBy(
            () ->
                filesService.openFile(
                    REQUESTER_ID,
                    Locale.ENGLISH,
                    COOKIE,
                    NODE_ID,
                    Optional.empty(),
                    Optional.empty()))
        .isInstanceOf(ServiceDependencyException.class);

    Assertions.assertThat(total("carbonio.docs.opens")).isZero();
  }

  @Test
  @DisplayName("uploadTemplate counts a creation by type and format only after the upload")
  void givenUploadTemplateShouldCountCreationOnlyOnSuccess() throws Exception {
    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenReturn("11111111-1111-1111-1111-111111111111");
    for (FileType type : new FileType[] {FileType.MS_PRESENTATION, FileType.LIBRE_DOCUMENT}) {
      InsertFile insertFile = new InsertFile();
      insertFile.setType(type);
      insertFile.setFilename("New");
      insertFile.setDestinationFolderId("LOCAL_ROOT");
      filesService.uploadTemplate(REQUESTER_ID, insertFile);
    }

    when(filesClient.uploadFile(
            anyString(), anyString(), anyString(), anyString(), any(), anyLong()))
        .thenThrow(new FilesInternalClientException("over quota", 422, new RuntimeException()))
        .thenThrow(new FilesInternalClientException("boom", 500, new RuntimeException()));
    InsertFile failing = new InsertFile();
    failing.setType(FileType.MS_DOCUMENT);
    failing.setFilename("New");
    failing.setDestinationFolderId("LOCAL_ROOT");
    Assertions.assertThatThrownBy(() -> filesService.uploadTemplate(REQUESTER_ID, failing))
        .isInstanceOf(AccountOverQuotaException.class);
    Assertions.assertThat(filesService.uploadTemplate(REQUESTER_ID, failing)).isEmpty();

    Assertions.assertThat(
            counter("carbonio.docs.creations", "type", "presentation", "format", "ooxml"))
        .isEqualTo(1);
    Assertions.assertThat(counter("carbonio.docs.creations", "type", "document", "format", "odf"))
        .isEqualTo(1);
    Assertions.assertThat(total("carbonio.docs.creations")).isEqualTo(2);
  }
}
