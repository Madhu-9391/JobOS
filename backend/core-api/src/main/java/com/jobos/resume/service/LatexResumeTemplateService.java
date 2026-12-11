package com.jobos.resume.service;

import com.jobos.common.latex.LatexEscaper;
import com.jobos.resume.dto.TailoredResumeContent;
import com.jobos.resume.entity.UserLatexTemplate;
import com.jobos.resume.repository.UserLatexTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Builds the default document, or fills a validated user-owned template. Dynamic resume data is
 * always escaped before replacement; a template is structure only, never a way to inject data.
 */
@Component
@RequiredArgsConstructor
public class LatexResumeTemplateService {
    private final UserLatexTemplateRepository templateRepository;

    public String buildLatexSource(UUID userId, TailoredResumeContent content) {
        return templateRepository.findByUserId(userId)
                .map(UserLatexTemplate::getSourceText)
                .map(template -> fillCustomTemplate(template, content))
                .orElseGet(() -> buildLatexSource(content));
    }

    public String buildLatexSource(TailoredResumeContent content) {
        StringBuilder tex = new StringBuilder();

        tex.append("\\documentclass[10pt,letterpaper]{article}\n");
        tex.append("\\usepackage[margin=0.75in]{geometry}\n");
        tex.append("\\usepackage{enumitem}\n");
        tex.append("\\usepackage{titlesec}\n");
        tex.append("\\usepackage{hyperref}\n");
        tex.append("\\pagestyle{empty}\n");
        tex.append("\\titleformat{\\section}{\\large\\bfseries}{}{0em}{}[\\titlerule]\n");
        tex.append("\\titlespacing{\\section}{0pt}{10pt}{6pt}\n");
        tex.append("\\setlist[itemize]{leftmargin=*,itemsep=1pt,topsep=2pt}\n");
        tex.append("\\begin{document}\n\n");

        tex.append("\\begin{center}\n");
        tex.append("{\\LARGE \\textbf{").append(escape(content.fullName())).append("}}\\\\[4pt]\n");
        tex.append(escape(content.contactLine())).append("\n");
        tex.append("\\end{center}\n\n");

        tex.append("\\section*{Summary}\n").append(escape(content.summary())).append("\n\n");
        tex.append("\\section*{Skills}\n")
                .append(String.join(" \\textbullet\\ ",
                        content.skills().stream().map(LatexEscaper::escape).toList()))
                .append("\n\n");

        tex.append("\\section*{Experience}\n");
        for (TailoredResumeContent.ExperienceEntry job : content.experience()) {
            tex.append("\\textbf{").append(escape(job.title())).append("}, ")
                    .append(escape(job.company())).append(" \\hfill ")
                    .append(escape(job.dates())).append("\\\\\n");
            tex.append("\\begin{itemize}\n");
            for (String bullet : job.bullets()) {
                tex.append("  \\item ").append(escape(bullet)).append("\n");
            }
            tex.append("\\end{itemize}\n\n");
        }

        tex.append("\\section*{Education}\n");
        tex.append("\\begin{itemize}\n");
        for (String line : content.educationLines()) {
            tex.append("  \\item ").append(escape(line)).append("\n");
        }
        tex.append("\\end{itemize}\n\n");
        tex.append("\\end{document}\n");
        return tex.toString();
    }

    /** Escapes all TeX metacharacters, including backslash command introducers, in user data. */
    static String escape(String input) {
        return LatexEscaper.escape(input);
    }

    private String fillCustomTemplate(String template, TailoredResumeContent content) {
        String experience = content.experience().stream().map(job -> {
            String bullets = job.bullets().stream().map(bullet -> "  \\item " + escape(bullet)).collect(java.util.stream.Collectors.joining("\n"));
            return "\\textbf{" + escape(job.title()) + "}, " + escape(job.company()) + " \\hfill " + escape(job.dates())
                    + "\\\\\n\\begin{itemize}\n" + bullets + "\n\\end{itemize}";
        }).collect(java.util.stream.Collectors.joining("\n\n"));
        String education = content.educationLines().stream().map(line -> "  \\item " + escape(line))
                .collect(java.util.stream.Collectors.joining("\n"));
        return template.replace("{{FULL_NAME}}", escape(content.fullName()))
                .replace("{{CONTACT_LINE}}", escape(content.contactLine()))
                .replace("{{SUMMARY}}", escape(content.summary()))
                .replace("{{SKILLS}}", String.join(" \\textbullet\\ ", content.skills().stream().map(LatexEscaper::escape).toList()))
                .replace("{{EXPERIENCE}}", experience)
                .replace("{{EDUCATION}}", education);
    }
}
