-- 기준 스키마: Alembic head 3a9c7e5b2d41 의 pg_dump(--schema-only). 이 파일은 고치지 않는다 — 변경은 V2 부터 새 파일로.

CREATE TYPE public.chat_message_role AS ENUM (
    'USER',
    'ASSISTANT'
);

CREATE TYPE public.chat_message_status AS ENUM (
    'GENERATING',
    'READY',
    'FAILED'
);

CREATE TYPE public.feedback_period_type AS ENUM (
    'WEEKLY',
    'MONTHLY',
    'ALL'
);

CREATE TYPE public.food_category AS ENUM (
    'PROCESSED',
    'GENERAL'
);

CREATE TYPE public.goal_status AS ENUM (
    'ACTIVE',
    'COMPLETED',
    'CANCELLED'
);

CREATE TYPE public.handoff_status AS ENUM (
    'PENDING',
    'REVIEWED',
    'RESOLVED'
);

CREATE TYPE public.handoff_trigger_type AS ENUM (
    'DOSAGE_QUESTION',
    'DISCONTINUATION_QUESTION',
    'PRESCRIPTION_QUESTION',
    'SEVERE_GI_SYMPTOM',
    'OTHER'
);

CREATE TYPE public.meal_item_source AS ENUM (
    'MODEL',
    'USER'
);

CREATE TYPE public.meal_status AS ENUM (
    'ANALYZING',
    'REVIEW_REQUIRED',
    'EVALUATED',
    'FAILED'
);

CREATE TYPE public.meal_type AS ENUM (
    'BREAKFAST',
    'LUNCH',
    'DINNER',
    'SNACK'
);

CREATE TYPE public.medication_stage AS ENUM (
    'PRE_DOSE',
    'INITIAL',
    'TITRATION',
    'MAINTENANCE',
    'REDUCED'
);

CREATE TYPE public.safety_status AS ENUM (
    'SAFE',
    'BLOCKED',
    'REVIEW_REQUIRED'
);

CREATE TYPE public.task_status AS ENUM (
    'PENDING',
    'PROCESSING',
    'DONE',
    'FAILED'
);

CREATE TABLE public.chat_conversations (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    meal_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    closed_at timestamp with time zone
);

CREATE TABLE public.chat_food_cards (
    id uuid NOT NULL,
    message_id uuid NOT NULL,
    "position" smallint NOT NULL,
    food_name character varying(255) NOT NULL,
    advice text NOT NULL,
    food_ref_id character varying(64)
);

CREATE TABLE public.chat_messages (
    id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    role public.chat_message_role NOT NULL,
    status public.chat_message_status NOT NULL,
    text text,
    safety_status public.safety_status,
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL
);

CREATE TABLE public.daily_feedback_sources (
    daily_feedback_id uuid NOT NULL,
    meal_feedback_id uuid NOT NULL
);

CREATE TABLE public.daily_feedbacks (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    feedback_date date NOT NULL,
    summary text,
    quantity_score numeric(5,2),
    quality_score numeric(5,2),
    satiety_score numeric(5,2),
    model_version character varying(64),
    safety_status public.safety_status DEFAULT 'REVIEW_REQUIRED'::public.safety_status NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    total_kcal numeric(12,3),
    total_protein_g numeric(12,3),
    total_fat_g numeric(12,3),
    total_carb_g numeric(12,3),
    total_fiber_g numeric(12,3),
    total_sodium_mg numeric(12,3)
);

CREATE TABLE public.food_refs (
    id character varying(64) NOT NULL,
    name character varying(255) NOT NULL,
    category public.food_category,
    origin_type character varying(128),
    serving_size numeric(10,3),
    calories numeric(10,3),
    carbohydrate_g numeric(10,3),
    protein_g numeric(10,3),
    fat_g numeric(10,3),
    fiber_g numeric(10,3),
    cholesterol_mg numeric(10,3),
    saturated_fat_g numeric(10,3),
    trans_fat_g numeric(10,3),
    sodium_mg numeric(10,3),
    dataset_version character varying(32) NOT NULL
);

CREATE TABLE public.long_term_feedback_sources (
    long_term_feedback_id uuid NOT NULL,
    daily_feedback_id uuid NOT NULL
);

CREATE TABLE public.long_term_feedbacks (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    period_type public.feedback_period_type NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    trend_summary text,
    recommendation text,
    chart_data jsonb,
    model_version character varying(64),
    safety_status public.safety_status DEFAULT 'REVIEW_REQUIRED'::public.safety_status NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.meal_feedbacks (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    meal_id uuid NOT NULL,
    body text,
    suggestions jsonb,
    reasoning text,
    model_version character varying(64),
    safety_status public.safety_status DEFAULT 'REVIEW_REQUIRED'::public.safety_status NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.meal_items (
    id uuid NOT NULL,
    meal_id uuid NOT NULL,
    food_ref_id character varying(64),
    original_food_name character varying(255) NOT NULL,
    display_name character varying(255) NOT NULL,
    estimated_amount_g numeric(8,2),
    confirmed_amount_g numeric(8,2),
    confidence numeric(4,3),
    source public.meal_item_source DEFAULT 'MODEL'::public.meal_item_source NOT NULL,
    raw_ai_result jsonb,
    confirmed_amount numeric(8,2),
    confirmed_unit character varying(32),
    estimated_amount numeric(8,2),
    estimated_unit character varying(32),
    manual_kcal numeric(10,3),
    manual_protein_g numeric(10,3),
    manual_fat_g numeric(10,3),
    manual_carb_g numeric(10,3),
    manual_fiber_g numeric(10,3),
    manual_sodium_mg numeric(10,3),
    CONSTRAINT ck_meal_items_confidence_range CHECK (((confidence IS NULL) OR ((confidence >= (0)::numeric) AND (confidence <= (1)::numeric)))),
    CONSTRAINT ck_meal_items_manual_nutrition_non_negative CHECK ((((manual_kcal IS NULL) OR (manual_kcal >= (0)::numeric)) AND ((manual_protein_g IS NULL) OR (manual_protein_g >= (0)::numeric)) AND ((manual_fat_g IS NULL) OR (manual_fat_g >= (0)::numeric)) AND ((manual_carb_g IS NULL) OR (manual_carb_g >= (0)::numeric)) AND ((manual_fiber_g IS NULL) OR (manual_fiber_g >= (0)::numeric)) AND ((manual_sodium_mg IS NULL) OR (manual_sodium_mg >= (0)::numeric))))
);

CREATE TABLE public.meals (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    medication_snapshot_id uuid NOT NULL,
    meal_type public.meal_type NOT NULL,
    image_key text,
    raw_text text,
    eaten_at timestamp with time zone NOT NULL,
    status public.meal_status DEFAULT 'ANALYZING'::public.meal_status NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    deleted_at timestamp with time zone,
    is_recalculation boolean DEFAULT false NOT NULL,
    total_kcal numeric(12,3),
    total_protein_g numeric(12,3),
    total_fat_g numeric(12,3),
    total_carb_g numeric(12,3),
    total_fiber_g numeric(12,3),
    total_sodium_mg numeric(12,3),
    skipped boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_meals_input_present CHECK (((image_key IS NOT NULL) OR (raw_text IS NOT NULL) OR skipped))
);

CREATE TABLE public.medical_handoff_logs (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    meal_id uuid,
    user_state_id uuid,
    trigger_type public.handoff_trigger_type NOT NULL,
    trigger_reason text,
    original_input text,
    status public.handoff_status DEFAULT 'PENDING'::public.handoff_status NOT NULL,
    reviewer_note text,
    detected_at timestamp with time zone NOT NULL,
    reviewed_at timestamp with time zone
);

CREATE TABLE public.medication_records (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    drug_name character varying(128) NOT NULL,
    dose_mg numeric(6,3) NOT NULL,
    injection_count integer NOT NULL,
    stage public.medication_stage NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_medication_records_ck_medication_records_period_order CHECK (((effective_to IS NULL) OR (effective_from <= effective_to)))
);

CREATE TABLE public.medication_snapshots (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    source_record_id uuid,
    drug_name character varying(128),
    dose_mg numeric(6,3),
    injection_count integer,
    stage public.medication_stage NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.qqs_evaluations (
    id uuid NOT NULL,
    meal_id uuid NOT NULL,
    stage_at_evaluation public.medication_stage NOT NULL,
    quantity_score numeric(5,2),
    quality_score numeric(5,2),
    satiety_score numeric(5,2),
    computed_at timestamp with time zone DEFAULT now() NOT NULL,
    intake_ratio_pct numeric
);

CREATE TABLE public.satiety_checkins (
    id uuid NOT NULL,
    meal_id uuid NOT NULL,
    checkin_offset_hours integer NOT NULL,
    satiety_pct integer NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_satiety_checkins_satiety_checkins_offset_range CHECK (((checkin_offset_hours >= 0) AND (checkin_offset_hours <= 48))),
    CONSTRAINT ck_satiety_checkins_satiety_checkins_pct_range CHECK (((satiety_pct >= 0) AND (satiety_pct <= 100)))
);

CREATE TABLE public.satiety_logs (
    id uuid NOT NULL,
    meal_id uuid NOT NULL,
    satiety_before integer,
    satiety_after integer,
    hunger_return_minutes integer,
    user_comment text,
    logged_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_satiety_logs_satiety_after_range CHECK (((satiety_after IS NULL) OR ((satiety_after >= 0) AND (satiety_after <= 100)))),
    CONSTRAINT ck_satiety_logs_satiety_before_range CHECK (((satiety_before IS NULL) OR ((satiety_before >= 0) AND (satiety_before <= 100))))
);

CREATE TABLE public.task_queue (
    id uuid NOT NULL,
    type text NOT NULL,
    payload jsonb NOT NULL,
    status public.task_status DEFAULT 'PENDING'::public.task_status NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_run_at timestamp with time zone DEFAULT now() NOT NULL,
    result jsonb,
    last_error text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_at timestamp with time zone,
    lease_token uuid,
    lease_expires_at timestamp with time zone
);

CREATE TABLE public.user_corrections (
    id uuid NOT NULL,
    meal_item_id uuid NOT NULL,
    original_value jsonb NOT NULL,
    corrected_value jsonb NOT NULL,
    corrected_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.user_goals (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    target_weight_kg numeric(5,2) NOT NULL,
    status public.goal_status DEFAULT 'ACTIVE'::public.goal_status NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.user_states (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    appetite_level integer,
    weight_kg numeric(5,2),
    gi_symptoms jsonb DEFAULT '[]'::jsonb NOT NULL,
    note text,
    recorded_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.users (
    id uuid NOT NULL,
    auth_provider character varying(32),
    provider_user_id character varying(128),
    email character varying(255),
    nickname character varying(64) NOT NULL,
    restrictions jsonb DEFAULT '[]'::jsonb NOT NULL,
    fcm_token character varying(255),
    fcm_token_updated_at timestamp with time zone,
    notification_enabled boolean DEFAULT true NOT NULL,
    baseline_meal_kcal numeric(7,2) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    height_cm numeric(4,1)
);

ALTER TABLE ONLY public.chat_conversations
    ADD CONSTRAINT pk_chat_conversations PRIMARY KEY (id);

ALTER TABLE ONLY public.chat_food_cards
    ADD CONSTRAINT pk_chat_food_cards PRIMARY KEY (id);

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT pk_chat_messages PRIMARY KEY (id);

ALTER TABLE ONLY public.daily_feedback_sources
    ADD CONSTRAINT pk_daily_feedback_sources PRIMARY KEY (daily_feedback_id, meal_feedback_id);

ALTER TABLE ONLY public.daily_feedbacks
    ADD CONSTRAINT pk_daily_feedbacks PRIMARY KEY (id);

ALTER TABLE ONLY public.food_refs
    ADD CONSTRAINT pk_food_refs PRIMARY KEY (id);

ALTER TABLE ONLY public.long_term_feedback_sources
    ADD CONSTRAINT pk_long_term_feedback_sources PRIMARY KEY (long_term_feedback_id, daily_feedback_id);

ALTER TABLE ONLY public.long_term_feedbacks
    ADD CONSTRAINT pk_long_term_feedbacks PRIMARY KEY (id);

ALTER TABLE ONLY public.meal_feedbacks
    ADD CONSTRAINT pk_meal_feedbacks PRIMARY KEY (id);

ALTER TABLE ONLY public.meal_items
    ADD CONSTRAINT pk_meal_items PRIMARY KEY (id);

ALTER TABLE ONLY public.meals
    ADD CONSTRAINT pk_meals PRIMARY KEY (id);

ALTER TABLE ONLY public.medical_handoff_logs
    ADD CONSTRAINT pk_medical_handoff_logs PRIMARY KEY (id);

ALTER TABLE ONLY public.medication_records
    ADD CONSTRAINT pk_medication_records PRIMARY KEY (id);

ALTER TABLE ONLY public.medication_snapshots
    ADD CONSTRAINT pk_medication_snapshots PRIMARY KEY (id);

ALTER TABLE ONLY public.qqs_evaluations
    ADD CONSTRAINT pk_qqs_evaluations PRIMARY KEY (id);

ALTER TABLE ONLY public.satiety_checkins
    ADD CONSTRAINT pk_satiety_checkins PRIMARY KEY (id);

ALTER TABLE ONLY public.satiety_logs
    ADD CONSTRAINT pk_satiety_logs PRIMARY KEY (id);

ALTER TABLE ONLY public.task_queue
    ADD CONSTRAINT pk_task_queue PRIMARY KEY (id);

ALTER TABLE ONLY public.user_corrections
    ADD CONSTRAINT pk_user_corrections PRIMARY KEY (id);

ALTER TABLE ONLY public.user_goals
    ADD CONSTRAINT pk_user_goals PRIMARY KEY (id);

ALTER TABLE ONLY public.user_states
    ADD CONSTRAINT pk_user_states PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT pk_users PRIMARY KEY (id);

ALTER TABLE ONLY public.chat_food_cards
    ADD CONSTRAINT uq_chat_food_cards_message_id_position UNIQUE (message_id, "position");

ALTER TABLE ONLY public.daily_feedbacks
    ADD CONSTRAINT uq_daily_feedbacks_user_id_feedback_date UNIQUE (user_id, feedback_date);

ALTER TABLE ONLY public.long_term_feedbacks
    ADD CONSTRAINT uq_long_term_feedbacks_user_id_period_type_period_start UNIQUE (user_id, period_type, period_start);

ALTER TABLE ONLY public.meal_feedbacks
    ADD CONSTRAINT uq_meal_feedbacks_meal_id UNIQUE (meal_id);

ALTER TABLE ONLY public.qqs_evaluations
    ADD CONSTRAINT uq_qqs_evaluations_meal_id UNIQUE (meal_id);

ALTER TABLE ONLY public.satiety_checkins
    ADD CONSTRAINT uq_satiety_checkins_meal_offset UNIQUE (meal_id, checkin_offset_hours);

ALTER TABLE ONLY public.satiety_logs
    ADD CONSTRAINT uq_satiety_logs_meal_id UNIQUE (meal_id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uq_users_auth_provider_provider_user_id UNIQUE (auth_provider, provider_user_id);

CREATE INDEX ix_chat_messages_conversation_id_created_at ON public.chat_messages USING btree (conversation_id, created_at);

CREATE INDEX ix_food_refs_name ON public.food_refs USING btree (name);

CREATE INDEX ix_food_refs_name_normalized ON public.food_refs USING btree (replace(replace((name)::text, ' '::text, ''::text), '_'::text, ''::text));

CREATE INDEX ix_long_term_feedbacks_user_id_period_start ON public.long_term_feedbacks USING btree (user_id, period_start);

CREATE INDEX ix_meal_feedbacks_user_id ON public.meal_feedbacks USING btree (user_id);

CREATE INDEX ix_meal_items_meal_id ON public.meal_items USING btree (meal_id);

CREATE INDEX ix_meals_user_id_eaten_at ON public.meals USING btree (user_id, eaten_at DESC) WHERE (deleted_at IS NULL);

CREATE INDEX ix_medical_handoff_logs_status_detected_at ON public.medical_handoff_logs USING btree (status, detected_at);

CREATE INDEX ix_medication_records_user_id_effective_from ON public.medication_records USING btree (user_id, effective_from);

CREATE INDEX ix_medication_snapshots_user_id ON public.medication_snapshots USING btree (user_id);

CREATE INDEX ix_task_queue_pending ON public.task_queue USING btree (next_run_at, created_at) WHERE (status = 'PENDING'::public.task_status);

CREATE INDEX ix_task_queue_processing ON public.task_queue USING btree (lease_expires_at) WHERE (status = 'PROCESSING'::public.task_status);

CREATE INDEX ix_user_corrections_meal_item_id ON public.user_corrections USING btree (meal_item_id);

CREATE INDEX ix_user_goals_user_id ON public.user_goals USING btree (user_id);

CREATE INDEX ix_user_states_user_id_recorded_at ON public.user_states USING btree (user_id, recorded_at DESC);

CREATE UNIQUE INDEX uq_chat_conversations_open ON public.chat_conversations USING btree (user_id) WHERE (closed_at IS NULL);

CREATE UNIQUE INDEX uq_medication_records_current ON public.medication_records USING btree (user_id) WHERE (effective_to IS NULL);

CREATE UNIQUE INDEX uq_user_goals_active ON public.user_goals USING btree (user_id) WHERE (status = 'ACTIVE'::public.goal_status);

CREATE UNIQUE INDEX uq_users_fcm_token_active ON public.users USING btree (fcm_token) WHERE (fcm_token IS NOT NULL);

ALTER TABLE ONLY public.chat_conversations
    ADD CONSTRAINT fk_chat_conversations_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.chat_conversations
    ADD CONSTRAINT fk_chat_conversations_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.chat_food_cards
    ADD CONSTRAINT fk_chat_food_cards_message_id_chat_messages FOREIGN KEY (message_id) REFERENCES public.chat_messages(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT fk_chat_messages_conversation_id_chat_conversations FOREIGN KEY (conversation_id) REFERENCES public.chat_conversations(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.daily_feedback_sources
    ADD CONSTRAINT fk_daily_feedback_sources_daily_feedback_id_daily_feedbacks FOREIGN KEY (daily_feedback_id) REFERENCES public.daily_feedbacks(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.daily_feedback_sources
    ADD CONSTRAINT fk_daily_feedback_sources_meal_feedback_id_meal_feedbacks FOREIGN KEY (meal_feedback_id) REFERENCES public.meal_feedbacks(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.daily_feedbacks
    ADD CONSTRAINT fk_daily_feedbacks_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.long_term_feedback_sources
    ADD CONSTRAINT fk_long_term_feedback_sources_daily_feedback_id_daily_feedbacks FOREIGN KEY (daily_feedback_id) REFERENCES public.daily_feedbacks(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.long_term_feedback_sources
    ADD CONSTRAINT fk_long_term_feedback_sources_long_term_feedback_id_lon_24c5 FOREIGN KEY (long_term_feedback_id) REFERENCES public.long_term_feedbacks(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.long_term_feedbacks
    ADD CONSTRAINT fk_long_term_feedbacks_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.meal_feedbacks
    ADD CONSTRAINT fk_meal_feedbacks_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.meal_feedbacks
    ADD CONSTRAINT fk_meal_feedbacks_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.meal_items
    ADD CONSTRAINT fk_meal_items_food_ref_id_food_refs FOREIGN KEY (food_ref_id) REFERENCES public.food_refs(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.meal_items
    ADD CONSTRAINT fk_meal_items_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.meals
    ADD CONSTRAINT fk_meals_medication_snapshot_id_medication_snapshots FOREIGN KEY (medication_snapshot_id) REFERENCES public.medication_snapshots(id) ON DELETE RESTRICT;

ALTER TABLE ONLY public.meals
    ADD CONSTRAINT fk_meals_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.medical_handoff_logs
    ADD CONSTRAINT fk_medical_handoff_logs_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.medical_handoff_logs
    ADD CONSTRAINT fk_medical_handoff_logs_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.medical_handoff_logs
    ADD CONSTRAINT fk_medical_handoff_logs_user_state_id_user_states FOREIGN KEY (user_state_id) REFERENCES public.user_states(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.medication_records
    ADD CONSTRAINT fk_medication_records_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.medication_snapshots
    ADD CONSTRAINT fk_medication_snapshots_source_record_id_medication_records FOREIGN KEY (source_record_id) REFERENCES public.medication_records(id) ON DELETE SET NULL;

ALTER TABLE ONLY public.medication_snapshots
    ADD CONSTRAINT fk_medication_snapshots_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.qqs_evaluations
    ADD CONSTRAINT fk_qqs_evaluations_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.satiety_checkins
    ADD CONSTRAINT fk_satiety_checkins_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.satiety_logs
    ADD CONSTRAINT fk_satiety_logs_meal_id_meals FOREIGN KEY (meal_id) REFERENCES public.meals(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.user_corrections
    ADD CONSTRAINT fk_user_corrections_meal_item_id_meal_items FOREIGN KEY (meal_item_id) REFERENCES public.meal_items(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.user_goals
    ADD CONSTRAINT fk_user_goals_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;

ALTER TABLE ONLY public.user_states
    ADD CONSTRAINT fk_user_states_user_id_users FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;
