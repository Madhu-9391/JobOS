package com.jobos.resume.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Extracts bounded, validated text from a resume file and feeds the same processing path as
 * pasted resume text. File extension, content signature and extracted text are all checked
 * before an upload is sent to the AI extraction pipeline.
 */
@Service
@Slf4j
public class ResumeFileTextExtractionService {

    private static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    private static final int MIN_TEXT_CHARS = 50;
    private static final int MAX_TEXT_CHARS = 50_000;
    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    public String extractText(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new UnsupportedResumeFileException("The uploaded file is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new UnsupportedResumeFileException("File is too large (maximum 10 MB)");
        }

        String filename = file.getOriginalFilename() == null
                ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try {
            byte[] bytes = file.getBytes();
            String extracted;
            if (filename.endsWith(".pdf")) {
                requirePdfSignature(bytes);
                extracted = extractFromPdf(bytes);
            } else if (filename.endsWith(".docx")) {
                requireZipSignature(bytes, "DOCX");
                extracted = extractFromDocx(bytes);
            } else if (filename.endsWith(".txt")) {
                extracted = decodeUtf8Text(bytes);
            } else {
                throw new UnsupportedResumeFileException(
                        "Unsupported file type. Upload a PDF, DOCX or UTF-8 TXT file.");
            }
            return validateExtractedText(extracted);
        } catch (UnsupportedResumeFileException ex) {
            throw ex;
        } catch (CharacterCodingException ex) {
            throw new UnsupportedResumeFileException("The TXT file is not valid UTF-8 text. Save it as UTF-8 and try again.");
        } catch (Exception ex) {
            // Parser exception messages may contain low-level paths or file internals. Keep those
            // in server logs and return a stable, actionable message to the user.
            log.warn("Resume file extraction failed for extension {} ({})",
                    safeExtension(filename), ex.getClass().getSimpleName());
            throw new UnsupportedResumeFileException(
                    "Could not read this resume file. Check that it is a valid, unprotected PDF, DOCX or UTF-8 TXT file.");
        }
    }

    private void requirePdfSignature(byte[] bytes) {
        if (!startsWith(bytes, PDF_SIGNATURE)) {
            throw new UnsupportedResumeFileException("The file extension says PDF, but its contents are not a PDF.");
        }
    }

    private void requireZipSignature(byte[] bytes, String type) {
        // OOXML DOCX documents are ZIP packages. The document parser performs the deeper
        // package validation (including required Word document parts).
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K'
                || !((bytes[2] == 3 && bytes[3] == 4)
                || (bytes[2] == 5 && bytes[3] == 6)
                || (bytes[2] == 7 && bytes[3] == 8))) {
            throw new UnsupportedResumeFileException("The file extension says " + type + ", but its contents are not a valid Office package.");
        }
    }

    static String extractFromPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new UnsupportedResumeFileException(
                        "This PDF is password-protected. Upload an unprotected copy.");
            }
            String text = new PDFTextStripper().getText(document);
            if (text.isBlank()) {
                throw new UnsupportedResumeFileException(
                        "No extractable text was found. This may be a scanned PDF; use a text-based PDF or paste the resume text.");
            }
            return text;
        } catch (InvalidPasswordException ex) {
            throw new UnsupportedResumeFileException(
                    "This PDF is password-protected. Upload an unprotected copy.");
        }
    }

    static String extractFromDocx(byte[] bytes) throws IOException {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            String text = extractor.getText();
            if (text.isBlank()) {
                throw new UnsupportedResumeFileException("No extractable text was found in this DOCX file.");
            }
            return text;
        }
    }

    private String decodeUtf8Text(byte[] bytes) throws CharacterCodingException {
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        if (text.indexOf('\0') >= 0) {
            throw new UnsupportedResumeFileException("The TXT file contains binary data. Upload a UTF-8 text file instead.");
        }
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private String validateExtractedText(String text) {
        String normalized = text == null ? "" : text.trim();
        if (normalized.length() < MIN_TEXT_CHARS) {
            throw new UnsupportedResumeFileException(
                    "The extracted resume is too short. Provide at least 50 characters of readable resume text.");
        }
        if (normalized.length() > MAX_TEXT_CHARS) {
            throw new UnsupportedResumeFileException(
                    "The extracted resume is too long. Keep it under 50,000 characters and upload it again.");
        }
        return normalized;
    }

    private boolean startsWith(byte[] value, byte[] prefix) {
        if (value == null || value.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if (value[i] != prefix[i]) return false;
        return true;
    }

    private String safeExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "(unknown)" : filename.substring(dot, Math.min(filename.length(), dot + 16));
    }

    public static class UnsupportedResumeFileException extends RuntimeException {
        public UnsupportedResumeFileException(String message) {
            super(message);
        }
    }
}
