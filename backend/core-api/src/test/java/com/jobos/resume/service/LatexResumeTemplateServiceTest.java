package com.jobos.resume.service;

import com.jobos.resume.dto.TailoredResumeContent;
import com.jobos.resume.repository.UserLatexTemplateRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class LatexResumeTemplateServiceTest {
    @Test
    void escapesBackslashSoResumeTextCannotIntroduceTexCommands() {
        String escaped = LatexResumeTemplateService.escape("\\input{secret}\\write18{touch /tmp/pwned}");
        assertFalse(escaped.contains("\\input"));
        assertFalse(escaped.contains("\\write18"));
        assertTrue(escaped.contains("\\textbackslash{}input"));
    }

    @Test
    void usesBuiltInSourceWhenNoCustomTemplateIsSelected() {
        var content = new TailoredResumeContent("Test User", "test@example.test", "Java developer",
                List.of("Java"), List.of(), List.of("B.Tech"), List.of(), List.of());
        String source = new LatexResumeTemplateService(mock(UserLatexTemplateRepository.class)).buildLatexSource(content);
        assertTrue(source.contains("\\documentclass[10pt,letterpaper]{article}"));
        assertTrue(source.contains("Test User"));
        assertFalse(source.contains("{{FULL_NAME}}"));
        assertFalse(source.contains("\\write18"));
        assertFalse(source.contains("\\input{"));
    }


    @Test
    void preservesApplicationOwnedSkillBulletWhileEscapingSkillValues() {
        var content = new TailoredResumeContent("Test User", "test@example.test", "Java developer",
                List.of("Java", "Spring\\input{secret}"), List.of(), List.of("B.Tech"), List.of(), List.of());
        String source = new LatexResumeTemplateService(mock(UserLatexTemplateRepository.class)).buildLatexSource(content);

        assertTrue(source.contains("Java \\textbullet\\ Spring\\textbackslash{}input\\{secret\\}"));
        assertFalse(source.contains("\\input{"));
    }

    @Test
    void escapesTexMetacharacters() {
        String escaped = LatexResumeTemplateService.escape("A&B_50% {x} $y");
        assertEquals("A\\&B\\_50\\% \\{x\\} \\$y", escaped);
    }
}
