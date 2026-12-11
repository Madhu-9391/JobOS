package com.jobos.resume.service;

import com.jobos.common.exception.AuthException;
import com.jobos.resume.entity.UserLatexTemplate;
import com.jobos.resume.repository.UserLatexTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class UserLatexTemplateService {
    private static final int MAX_BYTES = 256 * 1024;
    private static final String[] REQUIRED = {
            "{{FULL_NAME}}", "{{CONTACT_LINE}}", "{{SUMMARY}}", "{{SKILLS}}", "{{EXPERIENCE}}", "{{EDUCATION}}"
    };
    private static final Pattern FORBIDDEN = Pattern.compile(
            "(?is)\\\\(write18|openout|read|input|include|includeonly|directlua|latelua|usepackage\\s*\\{\\s*shellesc\\s*})"
    );

    private final UserLatexTemplateRepository repository;

    @Transactional
    public UserLatexTemplate save(UUID userId, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new AuthException("LATEX_TEMPLATE_INVALID", "Upload a non-empty .tex template smaller than 256 KB.");
        }
        String filename = file.getOriginalFilename() == null ? "resume-template.tex" : file.getOriginalFilename().trim();
        if (!filename.toLowerCase(java.util.Locale.ROOT).endsWith(".tex") || filename.length() > 255) {
            throw new AuthException("LATEX_TEMPLATE_INVALID", "Custom resume templates must be .tex files.");
        }
        final String source;
        try {
            source = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new AuthException("LATEX_TEMPLATE_INVALID", "The template could not be read.");
        }
        validate(source);
        Instant now = Instant.now();
        UserLatexTemplate template = repository.findByUserId(userId)
                .orElseGet(() -> UserLatexTemplate.builder().userId(userId).createdAt(now).build());
        template.setOriginalFilename(filename);
        template.setSourceText(source);
        template.setUpdatedAt(now);
        return repository.save(template);

    }

    @Transactional(readOnly = true)
    public UserLatexTemplate get(UUID userId) {
        return repository.findByUserId(userId).orElse(null);
    }

    @Transactional
    public void delete(UUID userId) {
        repository.deleteByUserId(userId);
    }

    public static void validate(String source) {
        if (source == null || source.length() > MAX_BYTES) {
            throw new AuthException("LATEX_TEMPLATE_INVALID", "Template is empty or too large.");
        }
        if (!source.contains("\\documentclass") || !source.contains("\\begin{document}") ||
                !source.contains("\\end{document}")) {
            throw new AuthException("LATEX_TEMPLATE_INVALID", "Template must contain documentclass, begin{document}, and end{document}.");
        }
        for (String placeholder : REQUIRED) {
            if (!source.contains(placeholder)) {
                throw new AuthException("LATEX_TEMPLATE_PLACEHOLDERS_MISSING",
                        "Template must include all six placeholders: " + String.join(", ", REQUIRED));
            }
        }
        if (FORBIDDEN.matcher(source).find()) {
            throw new AuthException("LATEX_TEMPLATE_UNSAFE_COMMAND", "Template contains a TeX command that is not allowed for safe compilation.");
        }
    }
}
