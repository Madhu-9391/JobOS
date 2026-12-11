package com.jobos.referral.service;

import com.jobos.referral.dto.ContactResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Read-only contact DTO projection, preserving active and fuzzy search semantics. */
@Service
public class ContactReadService {
    private static final String BASE = """
        SELECT id,company,name,role,email,linkedin_url,source,confidence_score,
               created_at,email_verified,source_url
        FROM contacts WHERE user_id=? AND is_active=TRUE
        """;
    private static final RowMapper<ContactResponse> MAPPER=(r,i)->new ContactResponse(
        r.getObject("id",UUID.class),r.getString("company"),r.getString("name"),
        r.getString("role"),r.getString("email"),r.getString("linkedin_url"),
        r.getString("source"),r.getBigDecimal("confidence_score"),
        r.getObject("created_at",OffsetDateTime.class).toInstant(),
        r.getBoolean("email_verified"),r.getString("source_url"));
    private final JdbcTemplate jdbc;
    public ContactReadService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public List<ContactResponse> list(UUID userId,String company){
        return company==null
            ? jdbc.query(BASE+" ORDER BY created_at DESC",MAPPER,userId)
            : jdbc.query(BASE+" AND similarity(company,?) > 0.3 ORDER BY similarity(company,?) DESC",
                MAPPER,userId,company,company);
    }
}
