package com.jobos.automationprefs.repository;

import com.jobos.automationprefs.entity.UserAutomationPreferences;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserAutomationPreferencesRepository extends JpaRepository<UserAutomationPreferences, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UserAutomationPreferences p where p.userId = :userId")
    Optional<UserAutomationPreferences> findByUserIdForUpdate(@Param("userId") UUID userId);
}
