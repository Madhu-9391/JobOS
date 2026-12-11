package com.jobos.auth.repository;

import com.jobos.auth.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmailAndDeletedAtIsNull(String email);

    /** Serializes a user's Beast Mode runs so concurrent clicks cannot exceed the daily cap. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId and u.deletedAt is null")
    Optional<User> findActiveByIdForUpdate(@Param("userId") UUID userId);

    Optional<User> findByOauthProviderAndOauthId(String oauthProvider, String oauthId);

    boolean existsByEmailAndDeletedAtIsNull(String email);

    // Admin panel: paginated listing and dashboard counts. Deliberately plain JpaRepository
    // derived queries rather than a native query - the users table is never going to be
    // large enough for a single job seeker's own instance of JobOS to need anything fancier.
    Page<User> findByDeletedAtIsNull(Pageable pageable);

    Page<User> findByDeletedAtIsNotNull(Pageable pageable);

    long countByDeletedAtIsNull();

    long countByDeletedAtIsNotNull();

    long countByBeastModeEnabledTrue();
}
