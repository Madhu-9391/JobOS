package com.jobos.resume.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Runs Tectonic and Pandoc in an isolated temporary directory. Compiler output is redirected
 * to a file instead of a PIPE: waiting for process exit before consuming a PIPE can deadlock
 * when a verbose compiler fills the operating-system pipe buffer.
 */
@Service
@Slf4j
public class ResumeCompilationService {

    private static final long COMPILE_TIMEOUT_SECONDS = 60;
    private static final int MAX_LOG_BYTES = 12_000;

    public record CompilationResult(Optional<byte[]> pdf, Optional<byte[]> docx) {
        public void validateForApplication(List<String> expectedFragments) {
            if (pdf.isEmpty()) throw invalid("The resume compiler did not produce the required PDF.");
            try {
                checkContent("PDF", ResumeFileTextExtractionService.extractFromPdf(pdf.get()), expectedFragments);
                if (docx.isPresent()) {
                    checkContent("DOCX", ResumeFileTextExtractionService.extractFromDocx(docx.get()), expectedFragments);
                }
            } catch (IOException | ResumeFileTextExtractionService.UnsupportedResumeFileException e) {
                throw invalid("The generated resume could not be read back. Check the resume template and compiler.");
            }
        }

        private static void checkContent(String format, String text, List<String> expected) {
            String normalized = normalize(text);
            if (normalized.isEmpty() || expected.stream().filter(java.util.Objects::nonNull)
                    .map(CompilationResult::normalize).anyMatch(fragment -> !normalized.contains(fragment))) {
                throw invalid("The generated " + format + " is missing readable resume content. Check the template.");
            }
        }

        private static String normalize(String text) {
            return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
                    .toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}+#@]+", "");
        }

        private static com.jobos.common.exception.AuthException invalid(String message) {
            return new com.jobos.common.exception.AuthException("RESUME_ARTIFACT_INVALID", message);
        }
    }

    public CompilationResult compile(String latexSource) {
        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("jobos-resume-");
            Path texFile = workDir.resolve("resume.tex");
            Files.writeString(texFile, latexSource);
            return new CompilationResult(
                    runTool(workDir, List.of("tectonic", "--untrusted", "--only-cached", texFile.toString()), workDir.resolve("resume.pdf"), "Tectonic"),
                    runTool(workDir, List.of("pandoc", "--sandbox", texFile.toString(), "-o", workDir.resolve("resume.docx").toString()),
                            workDir.resolve("resume.docx"), "Pandoc"));
        } catch (IOException e) {
            log.error("Failed to prepare temp directory for resume compilation", e);
            return new CompilationResult(Optional.empty(), Optional.empty());
        } finally {
            if (workDir != null) deleteRecursively(workDir);
        }
    }

    private Optional<byte[]> runTool(Path workDir, List<String> command, Path expectedOutput, String tool) {
        Path logFile = workDir.resolve(tool.toLowerCase() + ".log");
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(workDir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(logFile.toFile());
            builder.environment().put("TECTONIC_UNTRUSTED_MODE", "1");
            process = builder.start();

            if (!process.waitFor(COMPILE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroy();
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
                log.warn("{} conversion timed out after {}s", tool, COMPILE_TIMEOUT_SECONDS);
                return Optional.empty();
            }

            if (process.exitValue() != 0 || !Files.isRegularFile(expectedOutput)) {
                log.warn("{} failed (exit {}): {}", tool, process.exitValue(), readLogTail(logFile));
                return Optional.empty();
            }
            return Optional.of(Files.readAllBytes(expectedOutput));
        } catch (IOException e) {
            log.warn("{} binary not available or failed to start: {}", tool, e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            if (process != null && process.isAlive()) process.destroyForcibly();
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private String readLogTail(Path logFile) {
        try {
            if (!Files.exists(logFile)) return "(no compiler output)";
            long size = Files.size(logFile);
            try (var input = Files.newInputStream(logFile)) {
                if (size > MAX_LOG_BYTES) input.skip(size - MAX_LOG_BYTES);
                return new String(input.readNBytes(MAX_LOG_BYTES), StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
            return "(compiler output unavailable)";
        }
    }

    private void deleteRecursively(Path path) {
        try (var walk = Files.walk(path)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try { Files.deleteIfExists(p); }
                catch (IOException ignored) { /* best-effort temporary directory cleanup */ }
            });
        } catch (IOException e) {
            log.debug("Failed to clean up temp compilation directory {}: {}", path, e.getMessage());
        }
    }
}
