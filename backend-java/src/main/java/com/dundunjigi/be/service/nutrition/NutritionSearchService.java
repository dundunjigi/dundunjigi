package com.dundunjigi.be.service.nutrition;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.text.PythonStrings;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.repository.FoodRefSearchRepository.Match;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공공 DB 후보 검색. 정본 backend/app/services/nutrition.py 의 {@code search_candidates}.
 *
 * <p>두 단계다 — 1) 토큰이 전부 들어간 이름(부분일치), 2) 그걸로 {@code limit} 을 못 채웠을 때만 두 글자 조각이
 * 많이 겹치는 순(퍼지). 비용 상한은 인증이 아니라 단어 수 · 조각 수로 건다(X-User-Id 는 인증이 아니다).
 *
 * <p>길이 · 개수는 모두 <b>코드 포인트</b>로 센다 — Python {@code len} · 슬라이스와 같아야 이모지에서 어긋나지 않는다.
 */
@Service
public class NutritionSearchService {

    /** 정규화 뒤 최소 길이. 한글은 한 글자가 단어라 1 이다 — 실질적으로 "정규화하면 빈 입력" 을 막는다. */
    static final int MIN_QUERY_LENGTH = 1;

    /** 단어 수 상한. 조용히 버리지 않고 거부한다 — 버리면 친 단어가 빠졌는데도 결과가 그럴듯해 보인다. */
    static final int MAX_QUERY_TOKENS = 12;

    /** 퍼지 조각 수 상한. 이쪽은 앞에서 자른다(근사 검색이라 성격이 바뀌지 않는다). */
    static final int MAX_FUZZY_FRAGMENTS = 8;

    private final FoodRefSearchRepository foods;

    public NutritionSearchService(FoodRefSearchRepository foods) {
        this.foods = foods;
    }

    /** 관련도 순 후보. 없으면 빈 목록. 검색어 규칙 위반은 422 — 메시지는 Python 서비스의 ValueError 문구 그대로. */
    @Transactional(readOnly = true)
    public NutritionCandidates search(String query, int limit) {
        List<String> tokens = tokenize(query);
        String rejected = rejection(tokens);
        if (rejected != null) {
            throw new ApiError(ErrorCode.VALIDATION_ERROR, rejected, 422);
        }
        return new NutritionCandidates(find(tokens, limit).stream().map(NutritionSearchService::toCandidate).toList());
    }

    /**
     * 음식명으로 찾은 1위 후보의 id — Python {@code services.nutrition.resolve_by_name}. 후보 목록 맨 위와 같은 음식이다
     * ({@code limit=1} 이어도 1위는 같다: 부분일치는 같은 정렬의 LIMIT, 퍼지는 부분일치가 0건일 때만 1위를 채운다).
     * 후보가 없거나 검색어로 쓸 수 없는 이름(정규화하면 빈 문자열 · 단어 수 초과)이면 empty.
     *
     * <p>바깥 트랜잭션이 있으면 거기 참여한다(REQUIRED) — readOnly 는 참여한 트랜잭션을 바꾸지 않는다.
     * DB 오류로 빠져나가도 바깥을 rollback-only 로 찍지 않는다({@code noRollbackFor}) — 분석 작업은 SAVEPOINT 안에서
     * 이 메서드를 부르고, 실패하면 SAVEPOINT 만 되돌린 뒤 같은 트랜잭션으로 FAILED 를 커밋한다.
     */
    @Transactional(readOnly = true, noRollbackFor = DataAccessException.class)
    public Optional<String> resolveByName(String name) {
        return firstMatch(name).map(Match::id);
    }

    /**
     * 1위 후보를 먹은 양({@code amountG})만큼 환산해 돌려준다 — Python {@code resolve_by_name}. 환산 근거가 없으면
     * {@code nutrition} 이 null. 트랜잭션 규칙은 {@link #resolveByName} 과 같다.
     */
    @Transactional(readOnly = true, noRollbackFor = DataAccessException.class)
    public Optional<NutritionMatch> resolveMatch(String name, BigDecimal amountG) {
        return firstMatch(name).map(m -> new NutritionMatch(m.id(), NutritionMath.scale(m, amountG)));
    }

    /** id 로 바로 환산 — Python {@code resolve_by_food_ref_id}. 없는 id 는 예외, 환산 불가는 null. */
    @Transactional(readOnly = true)
    public NutritionInfo resolveByFoodRefId(String id, BigDecimal amountG) {
        Match m = foods.findById(id)
                .orElseThrow(() -> new FoodRefNotFoundException("food_ref " + id + " 를 찾을 수 없습니다."));
        return NutritionMath.scale(m, amountG);
    }

    /** {@code {id: 공공 DB 이름}} — 하나라도 없으면 예외 (Python {@code get_food_names}). */
    @Transactional(readOnly = true)
    public Map<String, String> foodNames(Collection<String> ids) {
        Set<String> wanted = new LinkedHashSet<>(ids);
        Map<String, String> names = foods.namesByIds(wanted);
        // TreeSet<String> 은 UTF-16 순이라 BMP 밖 문자에서 Python 코드포인트 순과 갈린다 — 코드포인트로 비교한다.
        Set<String> missing = new TreeSet<>(NutritionSearchService::compareCodePoints);
        wanted.stream().filter(id -> !names.containsKey(id)).forEach(missing::add);
        if (!missing.isEmpty()) {
            throw new FoodRefNotFoundException("food_ref " + String.join(", ", missing) + " 를 찾을 수 없습니다.");
        }
        return names;
    }

    private static int compareCodePoints(String a, String b) {
        return java.util.Arrays.compare(a.codePoints().toArray(), b.codePoints().toArray());
    }

    private Optional<Match> firstMatch(String name) {
        List<String> tokens = tokenize(name);
        if (rejection(tokens) != null) {
            return Optional.empty();
        }
        return find(tokens, 1).stream().findFirst();
    }

    /** 검색어 규칙 위반이면 그 메시지 (Python {@code _search_food_refs} 의 ValueError), 아니면 null. */
    private static String rejection(List<String> tokens) {
        int longest = tokens.stream().mapToInt(t -> t.codePointCount(0, t.length())).max().orElse(0);
        if (longest < MIN_QUERY_LENGTH) {
            return "검색어를 입력해 주세요.";
        }
        if (tokens.size() > MAX_QUERY_TOKENS) {
            return "검색어는 " + MAX_QUERY_TOKENS + " 단어까지 가능합니다.";
        }
        return null;
    }

    private List<Match> find(List<String> tokens, int limit) {
        List<Match> exact = foods.searchByTokens(tokens, limit);
        List<Match> found = new ArrayList<>(exact);
        // 조각이 하나뿐이면 2단계 조건이 1단계와 같아져 새로 찾는 게 없다 — 돌리지 않는다(Python 과 같은 가드).
        List<String> bigrams = bigrams(tokens);
        if (found.size() < limit && bigrams.size() > 1) {
            found.addAll(foods.searchByBigrams(bigrams, minOverlap(bigrams), limit - found.size(),
                    exact.stream().map(Match::id).toList()));
        }
        return found;
    }

    /**
     * Python {@code str.split()}(유니코드 공백 전부)으로 쪼개고 토큰마다 {@code normalize_name}(ASCII 공백 · 밑줄 제거).
     * 정규화해서 빈 토큰은 버린다 — 빈 조각은 퍼지 점수에서 모든 행에 1점을 준다.
     */
    static List<String> tokenize(String query) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        query.codePoints().forEach(cp -> {
            if (PythonStrings.isSpace(cp)) {
                addNormalized(tokens, current);
            } else {
                current.appendCodePoint(cp);
            }
        });
        addNormalized(tokens, current);
        return tokens;
    }

    private static void addNormalized(List<String> tokens, StringBuilder raw) {
        String normalized = raw.toString().replace(" ", "").replace("_", "");
        if (!normalized.isEmpty()) {
            tokens.add(normalized);
        }
        raw.setLength(0);
    }

    /**
     * 토큰마다 두 글자씩 겹쳐 자른다(토큰 경계를 넘지 않는다). 두 글자 이하 토큰은 통째로 한 조각.
     * 순서를 지키며 중복을 지우고 앞 {@link #MAX_FUZZY_FRAGMENTS} 개만.
     */
    static List<String> bigrams(List<String> tokens) {
        Set<String> pieces = new LinkedHashSet<>();
        for (String token : tokens) {
            int[] cps = token.codePoints().toArray();
            for (int i = 0; i < Math.max(cps.length - 1, 1); i++) {
                pieces.add(new String(cps, i, Math.min(2, cps.length - i)));
            }
        }
        return pieces.stream().limit(MAX_FUZZY_FRAGMENTS).toList();
    }

    /** 조각의 절반 이상(올림, 최소 1)이 겹쳐야 후보다. */
    static int minOverlap(List<String> bigrams) {
        return Math.max(1, (bigrams.size() + 1) / 2);
    }

    /** 환산하지 않는다 — 성분은 servingSizeG 기준량 값 그대로. */
    private static FoodCandidate toCandidate(Match m) {
        return new FoodCandidate(m.id(), m.name(), number(m.servingSize()),
                new NutritionInfo(number(m.calories()), number(m.proteinG()), number(m.fatG()),
                        number(m.carbohydrateG()), number(m.fiberG()), number(m.sodiumMg())));
    }

    /** Python 은 Decimal 을 float 로 내보낸다 — JSON 숫자. */
    private static Double number(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
