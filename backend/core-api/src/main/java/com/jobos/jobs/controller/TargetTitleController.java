package com.jobos.jobs.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/jobs/target-titles")
@RequiredArgsConstructor
public class TargetTitleController {
    private final JdbcTemplate jdbc;

    public record Selection(@NotNull @Size(max = 20) List<@NotBlank @Size(max = 100)
            @Pattern(regexp = "(?s).*[\\p{L}\\p{N}].*") String> titles) {}

    @GetMapping
    public Selection get(Authentication auth) {
        return new Selection(jdbc.queryForList(
                "SELECT unnest(titles) FROM user_target_titles WHERE user_id = ?", String.class, auth.getPrincipal()));
    }

    @PutMapping
    public Selection save(Authentication auth, @Valid @RequestBody Selection selection) {
        var unique = new LinkedHashMap<String, String>();
        for (String raw : selection.titles()) {
            String title = raw.strip().replaceAll("\\s+", " ");
            unique.putIfAbsent(title.toLowerCase(Locale.ROOT), title);
        }
        List<String> titles = List.copyOf(unique.values());
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO user_target_titles(user_id, titles) VALUES (?, ?)
                    ON CONFLICT (user_id) DO UPDATE SET titles = excluded.titles
                    """);
            statement.setObject(1, (UUID) auth.getPrincipal());
            statement.setArray(2, connection.createArrayOf("text", titles.toArray(String[]::new)));
            return statement;
        });
        return new Selection(titles);
    }
}
