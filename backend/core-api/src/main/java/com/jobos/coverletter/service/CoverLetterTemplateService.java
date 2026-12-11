package com.jobos.coverletter.service;

import com.jobos.common.latex.LatexEscaper;
import org.springframework.stereotype.Component;

@Component
public class CoverLetterTemplateService {

    public String buildLatexSource(String fullName, String company, String jobTitle, String bodyText) {
        StringBuilder tex = new StringBuilder();
        tex.append("\\documentclass[11pt,letterpaper]{article}\n");
        tex.append("\\usepackage[margin=1in]{geometry}\n");
        tex.append("\\pagestyle{empty}\n");
        tex.append("\\setlength{\\parindent}{0pt}\n");
        tex.append("\\setlength{\\parskip}{10pt}\n");
        tex.append("\\begin{document}\n\n");

        tex.append(LatexEscaper.escape(fullName)).append("\\\\\n\n");
        tex.append("\\textbf{Re: ").append(LatexEscaper.escape(jobTitle)).append(" at ").append(LatexEscaper.escape(company)).append("}\n\n");

        // Body paragraphs: split on blank lines so the LLM's natural paragraph breaks survive.
        for (String paragraph : bodyText.split("\\n\\s*\\n")) {
            String trimmed = paragraph.trim();
            if (!trimmed.isEmpty()) {
                tex.append(LatexEscaper.escape(trimmed)).append("\n\n");
            }
        }

        tex.append("\\end{document}\n");
        return tex.toString();
    }

}
