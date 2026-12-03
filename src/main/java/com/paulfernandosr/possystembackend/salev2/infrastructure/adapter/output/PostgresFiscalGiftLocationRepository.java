package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.output;

import com.paulfernandosr.possystembackend.salev2.domain.port.output.FiscalGiftLocationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PostgresFiscalGiftLocationRepository implements FiscalGiftLocationRepository {
    private final JdbcClient jdbcClient;

    @Override
    public boolean isKnownDistrict(String ubigeo) {
        return jdbcClient.sql("""
                SELECT EXISTS (SELECT 1 FROM district_catalog
                  WHERE CASE WHEN length(code) = 6 THEN code
                    WHEN length(province_code) = 4 THEN province_code || code
                    ELSE department_code || province_code || code END = ?)
                """).param(ubigeo).query(Boolean.class).single();
    }
}
