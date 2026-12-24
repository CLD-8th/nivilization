-- 기존 DB에 한 번 적용한다.
-- schema.sql의 CREATE TABLE IF NOT EXISTS는 기존 games 컬럼을 변경하지 않는다.

ALTER TABLE games
    ADD COLUMN started_at DATETIME(3) NULL AFTER status;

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
    updated_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                   ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (replay_file_id),
    UNIQUE KEY uq_replay_files_game_kind (game_id, kind),
    KEY ix_replay_files_game_status (game_id, status),
    CONSTRAINT fk_replay_files_game
        FOREIGN KEY (game_id) REFERENCES games (game_id)
);
