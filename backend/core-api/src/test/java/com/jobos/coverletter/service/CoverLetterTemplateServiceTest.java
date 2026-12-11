package com.jobos.coverletter.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoverLetterTemplateServiceTest {
    private final CoverLetterTemplateService service = new CoverLetterTemplateService();

    @Test
    void escapesTexCommandIntroducersInAllExternalFields() {
        String source = service.buildLatexSource(
                "Test \\input{/etc/passwd}",
                "Example \\write18{touch /tmp/pwned}",
                "Engineer \\include{secret}",
                "Body \\input{secret}\n\nSecond paragraph \\catcode`\\%=12"
        );

        assertFalse(source.contains("\\input{"));
        assertFalse(source.contains("\\write18"));
        assertFalse(source.contains("\\include{"));
        assertFalse(source.contains("\\catcode"));
        assertTrue(source.contains("\\textbackslash{}input"));
        assertTrue(source.contains("\\textbackslash{}write18"));
        assertTrue(source.contains("\\textbackslash{}include"));
    }

    @Test
    void escapesAllTexMetacharactersWithoutChangingParagraphBreaks() {
        String source = service.buildLatexSource("A&B_50% {x} $y ~z ^q", "Acme", "Role", "Line one\n\nLine two");

        assertTrue(source.contains("A\\&B\\_50\\% \\{x\\} \\$y \\textasciitilde{}z \\textasciicircum{}q"));
        assertTrue(source.contains("Line one\n\nLine two"));
    }
}
