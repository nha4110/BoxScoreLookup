package com.boxscore.backend.repository.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import com.boxscore.backend.domain.catalog.Sport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SportRepository {

    private static final String FIND_ACTIVE_SPORTS_SQL = """
            SELECT id, name, slug, description, is_active, created_at
            FROM catalog.sports
            WHERE is_active = TRUE
            ORDER BY name ASC, id ASC
            """;

    private final JdbcTemplate jdbcTemplate;

    public SportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Sport> findActive() {
        return jdbcTemplate.query(FIND_ACTIVE_SPORTS_SQL, this::mapSport);
    }

    private Sport mapSport(ResultSet resultSet, int rowNumber) throws SQLException {
        return new Sport(
                resultSet.getObject("id", UUID.class),
                resultSet.getString("name"),
                resultSet.getString("slug"),
                resultSet.getString("description"),
                resultSet.getBoolean("is_active"),
                resultSet.getObject("created_at", java.time.OffsetDateTime.class));
    }
}
