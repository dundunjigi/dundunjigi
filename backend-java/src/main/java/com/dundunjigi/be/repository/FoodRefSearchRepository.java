package com.dundunjigi.be.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 공공 DB 후보 검색. 정본 backend/app/crud/food.py 의 {@code search_by_tokens} · {@code search_by_bigrams}.
 *
 * <p>SQL 을 직접 적는 이유:
 * <ul>
 *   <li>정규화 식 {@code replace(replace(name,' ',''),'_','')} 이 {@code ix_food_refs_name_normalized} 와 글자까지 같아야 한다.
 *   <li>정렬 {@code (category = 'GENERAL') DESC} 는 NULL category 를 맨 앞에 둔다(DESC 의 NULLS FIRST) — Python 과 같은 식이어야
 *       같은 자리에 온다.
 *   <li>NUMERIC 의 NaN 을 엔티티(BigDecimal)로 읽으면 드라이버가 던진다. 문자열로 읽어 null 로 바꾼다(Python {@code _finite}).
 * </ul>
 * 검색어는 언제나 바인딩 파라미터로만 넘긴다.
 */
@Repository
public class FoodRefSearchRepository {

    /** 이름 비교용 정규화의 SQL 판 — Python {@code crud.food._normalized_name}. */
    static final String NORMALIZED_NAME = "replace(replace(name, ' ', ''), '_', '')";

    /** GENERAL 먼저, 짧은 이름 먼저, 그다음 이름 · id 로 고정 — Python {@code _candidate_order}. */
    static final String CANDIDATE_ORDER = "(category = 'GENERAL'::food_category) DESC, length(name), name, id";

    static final String COLUMNS =
            "id, name, serving_size::text AS serving_size, calories::text AS calories, protein_g::text AS protein_g, "
                    + "fat_g::text AS fat_g, carbohydrate_g::text AS carbohydrate_g, fiber_g::text AS fiber_g, "
                    + "sodium_mg::text AS sodium_mg";

    /** 후보 한 건. 성분은 {@code serving_size} 기준량 값이고, 없거나 NaN 이면 null. */
    public record Match(String id, String name, BigDecimal servingSize, BigDecimal calories, BigDecimal proteinG,
                        BigDecimal fatG, BigDecimal carbohydrateG, BigDecimal fiberG, BigDecimal sodiumMg) {}

    private static final RowMapper<Match> MAPPER = FoodRefSearchRepository::map;

    private final NamedParameterJdbcTemplate jdbc;

    public FoodRefSearchRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 토큰이 <b>전부</b> 들어간 이름 (AND). */
    public List<Match> searchByTokens(List<String> tokens, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit);
        List<String> where = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            where.add(contains("t" + i));
            params.addValue("t" + i, likePattern(tokens.get(i)));
        }
        String sql = "SELECT " + COLUMNS + " FROM food_refs WHERE " + String.join(" AND ", where)
                + " ORDER BY " + CANDIDATE_ORDER + " LIMIT :limit";
        return jdbc.query(sql, params, MAPPER);
    }

    /**
     * 두 글자 조각이 많이 겹치는 순 (오타 구제). 점수 = 들어 있는 조각 수, {@code minScore} 이상만.
     * {@code excludeIds} 는 부분일치가 이미 집은 행이고, 비어 있으면 조건을 붙이지 않는다(Python 과 같다).
     */
    public List<Match> searchByBigrams(List<String> bigrams, int minScore, int limit, List<String> excludeIds) {
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit).addValue("minScore", minScore);
        StringBuilder score = new StringBuilder("0");
        for (int i = 0; i < bigrams.size(); i++) {
            score.append(" + CASE WHEN ").append(contains("b" + i)).append(" THEN 1 ELSE 0 END");
            params.addValue("b" + i, likePattern(bigrams.get(i)));
        }
        String where = "(" + score + ") >= :minScore";
        if (!excludeIds.isEmpty()) {
            where += " AND id NOT IN (:exclude)";
            params.addValue("exclude", excludeIds);
        }
        String sql = "SELECT " + COLUMNS + " FROM food_refs WHERE " + where
                + " ORDER BY (" + score + ") DESC, " + CANDIDATE_ORDER + " LIMIT :limit";
        return jdbc.query(sql, params, MAPPER);
    }

    /** id 한 건 — 검색과 같은 칸 · 같은 text 읽기 (Python {@code crud.food.get_by_id}). */
    public Optional<Match> findById(String id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM food_refs WHERE id = :id", Map.of("id", id), MAPPER)
                .stream().findFirst();
    }

    /** 넘긴 id 중 실재하는 것 (Python {@code crud.food.existing_ids}). 성분을 읽지 않는다 — NaN 행이어도 안전하다. */
    public Set<String> existingIds(Set<String> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("SELECT id FROM food_refs WHERE id IN (:ids)",
                Map.of("ids", ids), String.class));
    }

    /** 실재하는 id 의 이름. 없는 id 는 결과에서 빠진다 (Python {@code get_names_by_ids}). */
    public Map<String, String> namesByIds(Set<String> ids) {
        Map<String, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        jdbc.query("SELECT id, name FROM food_refs WHERE id IN (:ids)", Map.of("ids", ids),
                (RowCallbackHandler) rs -> names.put(rs.getString("id"), rs.getString("name")));
        return names;
    }

    private static String contains(String param) {
        return NORMALIZED_NAME + " LIKE :" + param + " ESCAPE '\\'";
    }

    /**
     * {@code fragment} 를 포함하는 LIKE 패턴. 와일드카드는 글자로 취급한다 — 역슬래시를 <b>먼저</b> 막아야 방금 붙인
     * 이스케이프가 다시 escape 되지 않는다 (Python {@code _contains}).
     */
    static String likePattern(String fragment) {
        String escaped = fragment.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static Match map(ResultSet rs, int row) throws SQLException {
        return new Match(rs.getString("id"), rs.getString("name"),
                finite(rs.getString("serving_size")), finite(rs.getString("calories")),
                finite(rs.getString("protein_g")), finite(rs.getString("fat_g")),
                finite(rs.getString("carbohydrate_g")), finite(rs.getString("fiber_g")),
                finite(rs.getString("sodium_mg")));
    }

    /** NaN · ±Infinity 는 결측과 같다 (Python {@code services.nutrition._finite}). */
    static BigDecimal finite(String text) {
        if (text == null || text.equals("NaN") || text.endsWith("Infinity")) {
            return null;
        }
        return new BigDecimal(text);
    }
}
