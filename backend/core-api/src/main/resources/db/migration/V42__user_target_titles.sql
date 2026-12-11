CREATE TABLE user_target_titles (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    titles text[] NOT NULL CHECK (cardinality(titles) BETWEEN 0 AND 20)
);

CREATE FUNCTION jobos_title_words(title text) RETURNS text[]
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT array_remove(regexp_split_to_array(replace(lower(title), 'fullstack', 'full stack'),
                                               '[^[:alnum:]#+]+'), '');
$$;

CREATE FUNCTION jobos_matches_target_title(candidate uuid, job_title text) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT COALESCE((
        SELECT cardinality(p.titles) = 0 OR EXISTS (
            SELECT FROM unnest(p.titles) AS t(title)
            WHERE jobos_title_words(job_title) @> jobos_title_words(t.title)
        )
        FROM user_target_titles p WHERE p.user_id = candidate
    ), true);
$$;
