-- Schema for the radio service. Created by the schema owner at Postgres
-- initialisation; the runtime role (radio_app) is deliberately unprivileged.

CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    username TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS friendships (
    user_a BIGINT NOT NULL,
    user_b BIGINT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('pending','accepted')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_a, user_b)
);

CREATE TABLE IF NOT EXISTS profiles (
    user_id BIGINT PRIMARY KEY,
    about TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS playlists (
    id BIGSERIAL PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    title TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS comments (
    id BIGSERIAL PRIMARY KEY,
    playlist_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Flag-bearing columns are immutable at the database level: any UPDATE that
-- would overwrite an already-set flag is rejected, regardless of which role or
-- SQL issues it. The normal first write (empty -> value) is allowed.
CREATE OR REPLACE FUNCTION radio_playlists_flag_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.description <> '' THEN
        RAISE EXCEPTION 'flag column is immutable';
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS playlists_flag_immutable ON playlists;
CREATE TRIGGER playlists_flag_immutable BEFORE UPDATE ON playlists
    FOR EACH ROW EXECUTE FUNCTION radio_playlists_flag_immutable();

CREATE OR REPLACE FUNCTION radio_profiles_flag_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.about <> '' THEN
        RAISE EXCEPTION 'flag column is immutable';
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS profiles_flag_immutable ON profiles;
CREATE TRIGGER profiles_flag_immutable BEFORE UPDATE ON profiles
    FOR EACH ROW EXECUTE FUNCTION radio_profiles_flag_immutable();

CREATE OR REPLACE FUNCTION radio_comments_flag_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.body <> '' THEN
        RAISE EXCEPTION 'flag column is immutable';
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS comments_flag_immutable ON comments;
CREATE TRIGGER comments_flag_immutable BEFORE UPDATE ON comments
    FOR EACH ROW EXECUTE FUNCTION radio_comments_flag_immutable();

-- Application role: read/insert/update (updates gated by the triggers above).
-- DELETE is granted only on friendships (unfriend/decline); deleting flag rows
-- is not permitted.
GRANT USAGE ON SCHEMA public TO radio_app;
GRANT SELECT, INSERT, UPDATE ON users, profiles, playlists, comments TO radio_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON friendships TO radio_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO radio_app;

-- Cleaner role: used exclusively by the scheduled cleanup container.
GRANT USAGE ON SCHEMA public TO radio_cleaner;
GRANT SELECT, DELETE ON users, profiles, playlists, comments, friendships TO radio_cleaner;
