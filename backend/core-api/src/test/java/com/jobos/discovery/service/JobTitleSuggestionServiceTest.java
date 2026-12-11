package com.jobos.discovery.service;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JobTitleSuggestionServiceTest {
    @Test void keepsUnknownOccupationsAndDatabaseRolesInScope() {
        for (var title : List.of("Accountant", "Database Administrator"))
            assertEquals(List.of(title), JobTitleSuggestionService.suggest(title));
    }

    @Test void distinguishesJavaScriptFromJava() {
        assertEquals(List.of("JavaScript Developer", "JavaScript Engineer"),
                JobTitleSuggestionService.suggest("JavaScript Developer"));
        assertTrue(JobTitleSuggestionService.suggest("Java Developer").contains("Junior Java Developer"));
    }
}
