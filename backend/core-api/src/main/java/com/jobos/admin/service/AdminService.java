package com.jobos.admin.service;

import com.jobos.admin.dto.AdminUserResponse;
import com.jobos.admin.dto.SystemStatsResponse;
import com.jobos.aiprovider.service.UserAiProviderService;
import com.jobos.discovery.service.DiscoveryPurger;
import com.jobos.application.repository.ApplicationRepository;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.auth.security.RefreshTokenService;
import com.jobos.beastmode.repository.BeastModeRunRepository;
import com.jobos.common.exception.AuthException;
import com.jobos.coverletter.entity.CoverLetter;
import com.jobos.coverletter.repository.CoverLetterRepository;
import com.jobos.jobs.repository.JobRepository;
import com.jobos.referral.entity.ReferralEmail;
import com.jobos.referral.repository.ReferralEmailRepository;
import com.jobos.resume.entity.Resume;
import com.jobos.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Every method here is reachable only through /api/admin/**, which SecurityConfig has
 * required ROLE_ADMIN for since Phase 3 - this service and its controller are what that rule
 * was written for, finally built. No new authorization mechanism was needed: the JWT already
 * carries a role claim, JwtAuthFilter already grants a ROLE_<role> authority from it, and the
 * path-matcher rule already exists. This is purely the business logic layered on top of
 * infrastructure that was already correct and already waiting.
 */
@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final JobRepository jobRepository;
    private final ApplicationRepository applicationRepository;
    private final ResumeRepository resumeRepository;
    private final ReferralEmailRepository referralEmailRepository;
    private final CoverLetterRepository coverLetterRepository;
    private final BeastModeRunRepository beastModeRunRepository;
    private final RefreshTokenService refreshTokenService;
    private final UserAiProviderService userAiProviderService;
    private final DiscoveryPurger discoveryPurger;

    @Transactional(readOnly = true)
    public SystemStatsResponse getSystemStats() {
        return new SystemStatsResponse(
                userRepository.count(),
                userRepository.countByDeletedAtIsNull(),
                userRepository.countByDeletedAtIsNotNull(),
                userRepository.countByBeastModeEnabledTrue(),
                jobRepository.count(),
                applicationRepository.count(),
                resumeRepository.countByType(Resume.Type.TAILORED),
                referralEmailRepository.countByStatusIn(
                        List.of(ReferralEmail.Status.SENT, ReferralEmail.Status.DELIVERED,
                                ReferralEmail.Status.OPENED, ReferralEmail.Status.REPLIED)),
                coverLetterRepository.countByStatus(CoverLetter.Status.COMPLETE),
                beastModeRunRepository.count()
        );
    }

    @Transactional(readOnly = true)
    public Page<AdminUserResponse> listUsers(Pageable pageable, boolean includeDisabled) {
        Page<User> page = includeDisabled
                ? userRepository.findAll(pageable)
                : userRepository.findByDeletedAtIsNull(pageable);
        return page.map(this::toResponse);
    }

    @Transactional
    public AdminUserResponse updateUserRole(UUID adminUserId, UUID targetUserId, User.Role newRole) {
        if (adminUserId.equals(targetUserId) && newRole != User.Role.ADMIN) {
            // Prevents an admin from locking themselves out by demoting their own only admin
            // account - a real, easy-to-hit mistake in a single-admin setup like this one.
            throw new AuthException("CANNOT_DEMOTE_SELF", "You can't remove your own admin role");
        }

        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        user.setRole(newRole);
        userRepository.save(user);
        return toResponse(user);
    }

    /** Admin-initiated account disable - unlike AccountService.deleteAccount, no password
     *  confirmation is required or appropriate here, since the admin isn't the account owner. */
    @Transactional
    public AdminUserResponse disableUser(UUID targetUserId) {
        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        user.setDeletedAt(Instant.now());
        userRepository.save(user);
        refreshTokenService.revokeAllForUser(targetUserId);
        userAiProviderService.purgeAllForUser(targetUserId);
        discoveryPurger.purgeAllForUser(targetUserId);
        return toResponse(user);
    }

    @Transactional
    public AdminUserResponse enableUser(UUID targetUserId) {
        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new AuthException("USER_NOT_FOUND", "User not found"));
        user.setDeletedAt(null);
        userRepository.save(user);
        return toResponse(user);
    }

    private AdminUserResponse toResponse(User user) {
        return new AdminUserResponse(
                user.getId(), user.getEmail(), user.getFullName(), user.getRole().name(),
                user.isEmailVerified(), user.isBeastModeEnabled(), user.getOauthProvider() != null,
                user.getDeletedAt() != null, user.getCreatedAt()
        );
    }
}
