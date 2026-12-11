package com.jobos.referral.service;

import com.jobos.referral.dto.ContactResponse;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContactReadServiceTest {
    @Test void activeListMapsAllFieldsAndBindsUser() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        var user=UUID.randomUUID();
        var id=UUID.randomUUID();
        var time=OffsetDateTime.parse("2026-12-03T08:00:00Z");
        var score=new BigDecimal("0.8");
        var rs=mock(ResultSet.class);
        when(rs.getObject("id",UUID.class)).thenReturn(id);
        when(rs.getString("company")).thenReturn("Fixture Co");
        when(rs.getString("name")).thenReturn("Fixture Contact");
        when(rs.getString("source")).thenReturn("MANUAL");
        when(rs.getBigDecimal("confidence_score")).thenReturn(score);
        when(rs.getObject("created_at",OffsetDateTime.class)).thenReturn(time);
        when(rs.getBoolean("email_verified")).thenReturn(false);
        when(jdbc.query(anyString(),org.mockito.ArgumentMatchers.<RowMapper<ContactResponse>>any(),eq(user)))
            .thenAnswer(invocation -> {
                String sql=invocation.getArgument(0);
                assertTrue(sql.contains("user_id=? AND is_active=TRUE"));
                assertTrue(sql.contains("ORDER BY created_at DESC"));
                RowMapper<ContactResponse> mapper=invocation.getArgument(1);
                return List.of(mapper.mapRow(rs,0));
            });
        assertEquals(List.of(new ContactResponse(id,"Fixture Co","Fixture Contact",null,null,null,
            "MANUAL",score,time.toInstant(),false,null)),new ContactReadService(jdbc).list(user,null));
    }

    @Test void fuzzySearchPreservesThresholdAndParameterBinding() {
        var jdbc=mock(JdbcTemplate.class);
        var user=UUID.randomUUID();
        var company="Fixture Company";
        when(jdbc.query(anyString(),org.mockito.ArgumentMatchers.<RowMapper<ContactResponse>>any(),
            eq(user),eq(company),eq(company))).thenAnswer(invocation -> {
                String sql=invocation.getArgument(0);
                assertTrue(sql.contains("user_id=? AND is_active=TRUE"));
                assertTrue(sql.contains("similarity(company,?) > 0.3"));
                assertTrue(sql.contains("ORDER BY similarity(company,?) DESC"));
                return List.of();
            });
        assertTrue(new ContactReadService(jdbc).list(user,company).isEmpty());
    }
}
