package com.dundunjigi.be.domain.food;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code food_refs} — 공공 영양 DB 복제본. Python 대응 backend/app/models/food.py. 앱은 읽기만 한다(적재는 스크립트).
 *
 * <p>⚠️ NUMERIC 컬럼에 {@code NaN} 이 들어 있을 수 있다(Postgres NUMERIC 만 담는 값). 이 엔티티로 그런 행을 읽으면
 * 드라이버가 BigDecimal 변환에서 던진다. 후보 검색은 그래서 엔티티 대신 {@code FoodRefSearchRepository} 가
 * 문자열로 읽어 null 로 바꾼다.
 */
@Entity
@Immutable
@Table(name = "food_refs")
public class FoodRef {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 255)
    private String name;

    /** 공공 DB 적재 시 미분류면 NULL. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(columnDefinition = "food_category")
    private FoodCategory category;

    /** 식품기원명. */
    @Column(name = "origin_type", length = 128)
    private String originType;

    /** 영양성분함량기준량(g). */
    @Column(name = "serving_size", precision = 10, scale = 3)
    private BigDecimal servingSize;

    @Column(precision = 10, scale = 3)
    private BigDecimal calories;

    @Column(name = "carbohydrate_g", precision = 10, scale = 3)
    private BigDecimal carbohydrateG;

    @Column(name = "protein_g", precision = 10, scale = 3)
    private BigDecimal proteinG;

    @Column(name = "fat_g", precision = 10, scale = 3)
    private BigDecimal fatG;

    @Column(name = "fiber_g", precision = 10, scale = 3)
    private BigDecimal fiberG;

    @Column(name = "cholesterol_mg", precision = 10, scale = 3)
    private BigDecimal cholesterolMg;

    @Column(name = "saturated_fat_g", precision = 10, scale = 3)
    private BigDecimal saturatedFatG;

    @Column(name = "trans_fat_g", precision = 10, scale = 3)
    private BigDecimal transFatG;

    @Column(name = "sodium_mg", precision = 10, scale = 3)
    private BigDecimal sodiumMg;

    @Column(name = "dataset_version", nullable = false, length = 32)
    private String datasetVersion;

    protected FoodRef() {}

    public String getId() { return id; }
    public String getName() { return name; }
    public FoodCategory getCategory() { return category; }
    public String getOriginType() { return originType; }
    public BigDecimal getServingSize() { return servingSize; }
    public BigDecimal getCalories() { return calories; }
    public BigDecimal getCarbohydrateG() { return carbohydrateG; }
    public BigDecimal getProteinG() { return proteinG; }
    public BigDecimal getFatG() { return fatG; }
    public BigDecimal getFiberG() { return fiberG; }
    public BigDecimal getCholesterolMg() { return cholesterolMg; }
    public BigDecimal getSaturatedFatG() { return saturatedFatG; }
    public BigDecimal getTransFatG() { return transFatG; }
    public BigDecimal getSodiumMg() { return sodiumMg; }
    public String getDatasetVersion() { return datasetVersion; }
}
