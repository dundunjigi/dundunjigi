package com.dundunjigi.be.domain.meal;

import static com.dundunjigi.be.domain.meal.MealEditing.amountKey;
import static com.dundunjigi.be.domain.meal.MealEditing.canonicalUnit;
import static com.dundunjigi.be.domain.meal.MealEditing.compareText;
import static com.dundunjigi.be.domain.meal.MealEditing.isEditable;
import static com.dundunjigi.be.domain.meal.MealEditing.summarizeFoods;
import static com.dundunjigi.be.domain.meal.MealEditing.toColumnScale;
import static com.dundunjigi.be.domain.meal.MealStatus.ANALYZING;
import static com.dundunjigi.be.domain.meal.MealStatus.EVALUATED;
import static com.dundunjigi.be.domain.meal.MealStatus.FAILED;
import static com.dundunjigi.be.domain.meal.MealStatus.REVIEW_REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class MealEditingTest {

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    @Test void analyzing_initial_is_not_editable() { assertThat(isEditable(false, ANALYZING, false)).isFalse(); }
    @Test void analyzing_recalculation_is_editable() { assertThat(isEditable(false, ANALYZING, true)).isTrue(); }

    @Test void review_required_and_evaluated_are_editable() {
        assertThat(isEditable(false, REVIEW_REQUIRED, false)).isTrue();
        assertThat(isEditable(false, EVALUATED, false)).isTrue();
    }

    @Test void failed_and_skipped_are_not_editable() {
        assertThat(isEditable(false, FAILED, false)).isFalse();
        assertThat(isEditable(true, EVALUATED, false)).isFalse();
    }

    @Test void not_editable_messages() {
        assertThat(MealEditing.notEditableMessage(true, EVALUATED))
                .isEqualTo("식사 안 함으로 기록한 끼니는 음식을 고칠 수 없습니다. 지우고 다시 등록해 주세요.");
        assertThat(MealEditing.notEditableMessage(false, FAILED)).isEqualTo("FAILED 상태의 식사는 음식을 고칠 수 없습니다.");
    }

    @Test void confirmed_amount_is_the_sentinel() {
        MealItem confirmed = MealItem.user(UUID.randomUUID(), "빵", bd("2.00"), "개", null, null);
        ReflectionTestUtils.setField(confirmed, "estimatedAmountG", bd("100.00"));
        MealEditing.ResolvedAmount r = MealEditing.resolvedAmount(confirmed);
        assertThat(r.amountG()).isNull();
        assertThat(r.amount()).isEqualByComparingTo("2.00");
        assertThat(r.unit()).isEqualTo("개");

        MealItem unconfirmed = new MealItem();
        ReflectionTestUtils.setField(unconfirmed, "estimatedAmountG", bd("100.00"));
        ReflectionTestUtils.setField(unconfirmed, "estimatedAmount", bd("1.00"));
        ReflectionTestUtils.setField(unconfirmed, "estimatedUnit", "개");
        MealEditing.ResolvedAmount e = MealEditing.resolvedAmount(unconfirmed);
        assertThat(e.amountG()).isEqualByComparingTo("100.00");
        assertThat(e.amount()).isEqualByComparingTo("1.00");
        assertThat(e.unit()).isEqualTo("개");
    }

    @Test void same_two_pieces_compare_equal() {
        assertThat(amountKey(null, bd("2.00"), "개")).isEqualTo(amountKey(null, bd("2"), "개"));
    }

    @Test void gram_spellings_are_same_unit() {
        for (String u : new String[] {"g", "G", "그램", " g "}) {
            assertThat(canonicalUnit(u)).isEqualTo("g");
        }
        assertThat(canonicalUnit("밀리리터")).isEqualTo("ml");
        assertThat(canonicalUnit(null)).isNull();
    }

    @Test void ml_to_g_is_a_change() {
        assertThat(amountKey(bd("250.00"), bd("250"), "ml")).isNotEqualTo(amountKey(bd("250.00"), bd("250"), "g"));
    }

    @Test void compare_text_strips_exponent() {
        assertThat(compareText(bd("250.00"))).isEqualTo("250");
        assertThat(compareText(bd("0.00"))).isEqualTo("0");
        assertThat(compareText(null)).isNull();
    }

    @Test void summarize() {
        assertThat(summarizeFoods(List.of(new SelectedFood("A", "계란말이", bd("120.00"), "g"),
                new SelectedFood("B", "바나나", bd("100.50"), "g")))).isEqualTo("계란말이 120g, 바나나 100.5g");
    }

    @Test void column_scale_is_half_up() {
        assertThat(toColumnScale(bd("2.005"))).isEqualByComparingTo("2.01");
        assertThatThrownBy(() -> toColumnScale(bd("0.001"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void steps_by_state() {
        assertThat(MealEditing.steps(EVALUATED, false, true)).isEmpty();
        assertThat(MealEditing.steps(FAILED, false, false)).isEmpty();
        assertThat(MealEditing.steps(EVALUATED, false, false)).hasSize(3).allMatch(s -> s.state().equals("DONE"));
        assertThat(MealEditing.steps(ANALYZING, false, false)).isEqualTo(MealEditing.INITIAL_ANALYSIS_STEPS);
        assertThat(MealEditing.steps(ANALYZING, true, false)).isEqualTo(MealEditing.RECALCULATION_STEPS);
        assertThat(MealEditing.steps(REVIEW_REQUIRED, false, false)).isEqualTo(MealEditing.RECALCULATION_STEPS);
    }
}
