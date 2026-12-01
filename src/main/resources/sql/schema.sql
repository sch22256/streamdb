-- StreamDB – relationales Modell (PostgreSQL)
-- 6 Tabellen, zwei m:n-Beziehungen (movie_genre, movie_actor) und eine 1:n-Beziehung (review)

DROP TABLE IF EXISTS review, movie_actor, movie_genre, movie, actor, genre CASCADE;

CREATE TABLE genre (
    id   INT          PRIMARY KEY,
    name VARCHAR(50)  NOT NULL UNIQUE
);

CREATE TABLE actor (
    id         INT          PRIMARY KEY,
    first_name VARCHAR(100) NOT NULL,
    last_name  VARCHAR(100) NOT NULL,
    birth_year INT
);

CREATE TABLE movie (
    id           BIGINT       PRIMARY KEY,
    title        VARCHAR(200) NOT NULL,
    release_year INT          NOT NULL CHECK (release_year BETWEEN 1888 AND 2100),
    duration_min INT          NOT NULL CHECK (duration_min > 0),
    rating       NUMERIC(3,1) NOT NULL CHECK (rating BETWEEN 0 AND 10),
    price        NUMERIC(6,2) NOT NULL CHECK (price >= 0)
);

-- m:n Film <-> Genre
CREATE TABLE movie_genre (
    movie_id BIGINT NOT NULL REFERENCES movie (id) ON DELETE CASCADE,
    genre_id INT    NOT NULL REFERENCES genre (id),
    PRIMARY KEY (movie_id, genre_id)
);

-- m:n Film <-> Schauspieler, mit Attributen der Beziehung (Rolle, Reihenfolge im Abspann)
CREATE TABLE movie_actor (
    movie_id  BIGINT       NOT NULL REFERENCES movie (id) ON DELETE CASCADE,
    actor_id  INT          NOT NULL REFERENCES actor (id),
    role_name VARCHAR(100) NOT NULL,
    billing   INT          NOT NULL,
    PRIMARY KEY (movie_id, actor_id)
);

-- 1:n Film -> Review
CREATE TABLE review (
    id         BIGSERIAL    PRIMARY KEY,
    movie_id   BIGINT       NOT NULL REFERENCES movie (id) ON DELETE CASCADE,
    user_name  VARCHAR(100) NOT NULL,
    stars      INT          NOT NULL CHECK (stars BETWEEN 1 AND 5),
    comment    TEXT,
    created_at TIMESTAMPTZ  NOT NULL
);

-- Fremdschlüssel-Index: gehört zum Modell und existiert in JEDER Variante.
-- (PostgreSQL legt FK-Indizes nicht automatisch an; ohne ihn wäre ON DELETE CASCADE ein Full-Scan pro Film.)
CREATE INDEX ix_review_movie ON review (movie_id);
