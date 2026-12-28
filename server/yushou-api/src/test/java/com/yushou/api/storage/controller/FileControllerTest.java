package com.yushou.api.storage.controller;

import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import com.yushou.api.storage.service.FileService;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FileControllerTest {

    private FileService fileService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        fileService = mock(FileService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new FileController(fileService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private FileMetaResponse meta() {
        return new FileMetaResponse("1938471029384754001", "notes.txt", "text/plain", 5L,
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                "AVAILABLE", "ATTACHMENT", LocalDateTime.of(2026, 12, 23, 7, 10, 0));
    }

    @Test
    void uploadReturnsUnifiedEnvelopeWithFileMeta() throws Exception {
        when(fileService.upload(any(), eq("ATTACHMENT"))).thenReturn(meta());
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/files").file(file).param("bizType", "ATTACHMENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.fileId").value("1938471029384754001"))
                .andExpect(jsonPath("$.data.name").value("notes.txt"))
                .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.bizType").value("ATTACHMENT"));
    }

    @Test
    void metaAndDownloadUrlReturnEnvelope() throws Exception {
        when(fileService.getMeta(1L)).thenReturn(meta());
        mockMvc.perform(get("/api/files/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileId").value("1938471029384754001"));

        when(fileService.getDownloadUrl(1L)).thenReturn(
                new DownloadUrlResponse("1938471029384754001", "notes.txt", "https://example.com/dl", 600));
        mockMvc.perform(get("/api/files/1/download_url"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.downloadUrl").value("https://example.com/dl"))
                .andExpect(jsonPath("$.data.expiresIn").value(600));
    }

    @Test
    void signedContentReturnsRawStream() throws Exception {
        FileObject file = new FileObject();
        file.setId(1L);
        file.setName("notes.txt");
        file.setMimeType("text/plain");
        file.setSizeBytes(5L);
        file.setObjectKey("1000/202612/1");
        when(fileService.verifySignedAccess(1L, 9999999999L, "sig")).thenReturn(file);
        when(fileService.openContent(file)).thenReturn(new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));

        mockMvc.perform(get("/api/files/1/content")
                        .param("expires", "9999999999").param("signature", "sig"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("hello"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("notes.txt")));
    }

    @Test
    void maskedContentReturnsAttachmentForSensitiveDocument() throws Exception {
        when(fileService.openMaskedDownload(1L, 9999999999L, "sig"))
                .thenReturn(new com.yushou.api.storage.service.FileService.MaskedDownload(
                        "产品评审会纪要-脱敏.txt", "text/plain;charset=UTF-8",
                        "手机号 138****1234".getBytes(StandardCharsets.UTF_8)));

        mockMvc.perform(get("/api/files/1/masked_content")
                        .param("expires", "9999999999").param("signature", "sig"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment")))
                .andExpect(content().string("手机号 138****1234"));
    }

    @Test
    void notFoundMapsToA0420() throws Exception {
        when(fileService.getMeta(404L)).thenThrow(BizException.notFound("file not found: 404"));
        mockMvc.perform(get("/api/files/404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("A0420"))
                .andExpect(jsonPath("$.userTip").value("你要找的内容不存在或已被删除。"));
    }
}
