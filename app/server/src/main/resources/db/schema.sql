-- 로컬 MySQL과 시험용 스키마. ERD(노션)의 Games, Rules, Tiles를 옮김.
-- Countries는 ERD의 country_id(전체 유일 PK)와 서버의 국가 번호(판마다 1~4)가 맞지 않아 넣지 않음.
-- 서버가 시작할 때 자동으로 실행된다(DB_INIT_MODE, 기본 always). 모든 문장이 IF NOT EXISTS라 다시 실행해도 안전하다.
-- 이미 있는 테이블의 컬럼을 바꾸는 변경은 자동으로 적용되지 않는다. 그때는 ALTER를 직접 적용한다.

CREATE TABLE IF NOT EXISTS games (
    game_id           BIGINT   NOT NULL AUTO_INCREMENT,
    winner_country_id BIGINT   NULL,
    status            ENUM ('READY', 'RUNNING', 'ENDED') NOT NULL,
    started_at        DATETIME(3) NULL,
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at       DATETIME NULL,
    PRIMARY KEY (game_id)
);

-- 종료 게임 하나당 다음 게임 하나만 예약한다.
CREATE TABLE IF NOT EXISTS game_transitions (
    ended_game_id BIGINT NOT NULL,
    next_game_id  BIGINT NULL,
    status        ENUM ('PENDING', 'STARTED') NOT NULL DEFAULT 'PENDING',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at    DATETIME NULL,
    PRIMARY KEY (ended_game_id),
    UNIQUE KEY uq_game_transitions_next_game (next_game_id),
    CONSTRAINT fk_game_transitions_ended
        FOREIGN KEY (ended_game_id) REFERENCES games (game_id),
    CONSTRAINT fk_game_transitions_next
        FOREIGN KEY (next_game_id) REFERENCES games (game_id)
);

CREATE TABLE IF NOT EXISTS rules (
    game_id      BIGINT        NOT NULL,
    threshold    DECIMAL(5, 4) NOT NULL,
    initial_time INT           NOT NULL,
    max_time     INT           NOT NULL,
    extend_k     DECIMAL(8, 3) NOT NULL,
    map_width    INT           NOT NULL,
    map_height   INT           NOT NULL,
    created_at   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (game_id),
    CONSTRAINT fk_rules_game FOREIGN KEY (game_id) REFERENCES games (game_id)
);

CREATE TABLE IF NOT EXISTS tiles (
    tile_id            BIGINT NOT NULL AUTO_INCREMENT,
    game_id            BIGINT NOT NULL,
    initial_country_id BIGINT NULL,
    x                  INT    NOT NULL,
    y                  INT    NOT NULL,
    PRIMARY KEY (tile_id),
    UNIQUE KEY uq_tiles_game_xy (game_id, x, y),
    CONSTRAINT fk_tiles_game FOREIGN KEY (game_id) REFERENCES games (game_id)
);


-- 판당 하나의 리플레이 파일 메타데이터
CREATE TABLE IF NOT EXISTS replays (
    replay_id  BIGINT NOT NULL AUTO_INCREMENT,
    game_id    BIGINT NOT NULL,
    status     ENUM ('PROCESSING', 'READY') NOT NULL,
    object_key VARCHAR(1024) NULL,
    file_size  BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at DATETIME NULL,
    PRIMARY KEY (replay_id),
    UNIQUE KEY uq_replays_game (game_id),
    CONSTRAINT fk_replays_game
        FOREIGN KEY (game_id) REFERENCES games (game_id)
);

-- 게임별 S3 리플레이 파일 메타데이터. 기존 replays의 이벤트 적재 상태와 분리한다.
CREATE TABLE IF NOT EXISTS replay_files (
    replay_file_id BIGINT NOT NULL AUTO_INCREMENT,
    game_id        BIGINT NOT NULL,
    kind           ENUM ('FIRST_FALLEN', 'SECOND_FALLEN', 'FINAL') NOT NULL,
    country_id     BIGINT NULL,
    from_at        DATETIME(3) NOT NULL,
    to_at          DATETIME(3) NOT NULL,
    status         ENUM ('PROCESSING', 'READY') NOT NULL,
    object_key     VARCHAR(1024) NULL,
    file_size      BIGINT NULL,
    expires_at     DATETIME(3) NULL,
    attempt_count  INT NOT NULL DEFAULT 0,
    last_error     VARCHAR(1000) NULL,
    created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (replay_file_id),
    UNIQUE KEY uq_replay_files_game_kind (game_id, kind),
    KEY ix_replay_files_game_status (game_id, status),
    CONSTRAINT fk_replay_files_game
        FOREIGN KEY (game_id) REFERENCES games (game_id)
);


-- ERD Events: Redis Streams 이벤트의 RDS 영구 기록
-- Countries, Users 테이블은 현재 서버 스키마에 없어 해당 FK는 추가하지 않는다.
CREATE TABLE IF NOT EXISTS events (
    event_id            BIGINT NOT NULL AUTO_INCREMENT,
    game_id             BIGINT NOT NULL,
    timer_id            BIGINT NULL,
    stream_id           VARCHAR(64) NOT NULL,
    event_type          VARCHAR(32) NOT NULL,
    tile_id             BIGINT NULL,
    user_id             BIGINT NULL,
    country_id          BIGINT NULL,
    previous_country_id BIGINT NULL,
    killer_country_id   BIGINT NULL,
    request_id          VARCHAR(64) NULL,
    version             BIGINT NULL,
    created_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    UNIQUE KEY uq_events_game_stream (game_id, stream_id),
    KEY ix_events_game_created_event (game_id, created_at, event_id),
    KEY ix_events_game_type_created_event (game_id, event_type, created_at, event_id),
    KEY ix_events_game_version_created_event (game_id, version, created_at, event_id),
    CONSTRAINT fk_events_game
        FOREIGN KEY (game_id) REFERENCES games (game_id),
    CONSTRAINT fk_events_tile
        FOREIGN KEY (tile_id) REFERENCES tiles (tile_id)
);


-- 게임별 Redis Stream 소비 위치. 변환 실패 이벤트도 건너뛴 위치를 저장한다.
CREATE TABLE IF NOT EXISTS event_ingestion_cursors (
    game_id       BIGINT NOT NULL,
    last_stream_id VARCHAR(64) NOT NULL DEFAULT '0-0',
    updated_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (game_id),
    CONSTRAINT fk_event_ingestion_cursors_game
        FOREIGN KEY (game_id) REFERENCES games (game_id)
);


-- 변환할 수 없어 건너뛴 이벤트의 원인과 원본 필드 기록
CREATE TABLE IF NOT EXISTS event_ingestion_errors (
    error_id       BIGINT NOT NULL AUTO_INCREMENT,
    game_id        BIGINT NOT NULL,
    stream_id      VARCHAR(64) NOT NULL,
    event_type     VARCHAR(32) NULL,
    error_message  TEXT NOT NULL,
    raw_payload    TEXT NULL,
    failure_count  INT NOT NULL DEFAULT 1,
    created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (error_id),
    UNIQUE KEY uq_event_ingestion_errors_game_stream (game_id, stream_id),
    KEY ix_event_ingestion_errors_game_created (game_id, created_at),
    CONSTRAINT fk_event_ingestion_errors_game
        FOREIGN KEY (game_id) REFERENCES games (game_id)
);


-- 기존 DB 마이그레이션
-- 이미 events 테이블이 존재하는 DB에서 한 번 실행한다.
--
-- version 컬럼과 인덱스가 아직 없을 때 실행한다.
-- request_id가 이미 VARCHAR(64)라면 별도 변경하지 않아도 된다.
--
-- ALTER TABLE events
--     MODIFY COLUMN created_at DATETIME(3)
--         NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
--     ADD COLUMN version BIGINT NULL,
--     ADD KEY ix_events_game_version_created_event
--         (game_id, version, created_at, event_id);
--
-- 기존 이벤트의 version은 NULL이다.
-- Lua에서 version을 기록하기 시작한 신규 이벤트부터 값이 저장된다.
