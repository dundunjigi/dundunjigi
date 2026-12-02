package com.dundunjigi.be.service.nutrition;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.repository.FoodRefSearchRepository.Match;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
        int longest = tokens.stream().mapToInt(t -> t.codePointCount(0, t.length())).max().orElse(0);
        if (longest < MIN_QUERY_LENGTH) {
            throw new ApiError(ErrorCode.VALIDATION_ERROR, "검색어를 입력해 주세요.", 422);
        }
        if (tokens.size() > MAX_QUERY_TOKENS) {
            throw new ApiError(ErrorCode.VALIDATION_ERROR, "검색어는 " + MAX_QUERY_TOKENS + " 단어까지 가능합니다.", 422);
        }

        List<Match> exact = foods.searchByTokens(tokens, limit);
        List<Match> found = new ArrayList<>(exact);
        // 조각이 하나뿐이면 2단계 조건이 1단계와 같아져 새로 찾는 게 없다 — 돌리지 않는다(Python 과 같은 가드).
        List<String> bigrams = bigrams(tokens);
        if (found.size() < limit && bigrams.size() > 1) {
            found.addAll(foods.searchByBigrams(bigrams, minOverlap(bigrams), limit - found.size(),
                    exact.stream().map(Match::id).toList()));
        }
        return new NutritionCandidates(found.stream().map(NutritionSearchService::toCandidate).toList());
    }

    /**
     * Python {@code str.split()}(유니코드 공백 전부)으로 쪼개고 토큰마다 {@code normalize_name}(ASCII 공백 · 밑줄 제거).
     * 정규화해서 빈 토큰은 버린다 — 빈 조각은 퍼지 점수에서 모든 행에 1점을 준다.
     */
    static List<String> tokenize(String query) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        query.codePoints().forEach(cp -> {
            if (isPythonSpace(cp)) {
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
     * Python {@code str.isspace()}. Java {@link Character#isWhitespace} 와 다르다 — NBSP(U+00A0 · U+2007 · U+202F)와
     * U+0085 도 공백이다.
     */
    static boolean isPythonSpace(int cp) {
        return Character.isWhitespace(cp) || cp == 0x85 || cp == 0xA0 || cp == 0x2007 || cp == 0x202F;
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
