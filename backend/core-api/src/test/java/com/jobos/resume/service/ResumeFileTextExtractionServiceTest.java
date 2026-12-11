package com.jobos.resume.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class ResumeFileTextExtractionServiceTest {

    private final ResumeFileTextExtractionService service = new ResumeFileTextExtractionService();

    @Test
    void acceptsUtf8TxtAndRemovesLeadingBom() {
        String expected = "Jordan Example\nJava and Spring Boot engineer with measurable delivery experience.";
        byte[] bytes = ("\uFEFF" + expected).getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "resume.TXT", "text/plain", bytes);

        assertEquals(expected, service.extractText(file));
    }

    @Test
    void rejectsTxtThatContainsBinaryNulBytes() {
        byte[] bytes = new byte[80];
        java.util.Arrays.fill(bytes, (byte) 'A');
        bytes[12] = 0;
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain", bytes);

        assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
    }

    @Test
    void rejectsMalformedUtf8Text() {
        byte[] bytes = new byte[80];
        java.util.Arrays.fill(bytes, (byte) 'A');
        bytes[25] = (byte) 0xC3;
        bytes[26] = (byte) 0x28;
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain", bytes);

        var error = assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
        assertTrue(error.getMessage().contains("UTF-8"));
    }

    @Test
    void rejectsTextRenamedAsPdf() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf",
                "This is just text, not a valid PDF file and enough characters.".getBytes(StandardCharsets.UTF_8));

        var error = assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
        assertTrue(error.getMessage().contains("not a PDF"));
    }

    @Test
    void rejectsTextRenamedAsDocx() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "This is just text, not an Office package and enough characters.".getBytes(StandardCharsets.UTF_8));

        assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
    }

    @Test
    void rejectsShortExtractedResumeText() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain",
                "Too short".getBytes(StandardCharsets.UTF_8));

        var error = assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
        assertTrue(error.getMessage().contains("at least 50 characters"));
    }

    @Test
    void rejectsResumeTextOverTheSameLimitAsPasteUpload() {
        String text = "A".repeat(50_001);
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain",
                text.getBytes(StandardCharsets.UTF_8));

        var error = assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
        assertTrue(error.getMessage().contains("50,000 characters"));
    }

    @Test
    void rejectsFilesLargerThanTenMegabytesBeforeParsing() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain",
                new byte[10 * 1024 * 1024 + 1]);
        var error = assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
        assertTrue(error.getMessage().contains("10 MB"));
    }

    @Test
    void rejectsUnsupportedExtensions() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.rtf", "application/rtf",
                "A readable resume file but with an unsupported file extension.".getBytes(StandardCharsets.UTF_8));
        assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
    }

    @Test
    void rejectsEmptyFile() {
        MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain", new byte[0]);
        assertThrows(ResumeFileTextExtractionService.UnsupportedResumeFileException.class,
                () -> service.extractText(file));
    }
}
