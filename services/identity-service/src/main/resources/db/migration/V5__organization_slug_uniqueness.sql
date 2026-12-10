-- Preserve existing slugs while enforcing case-insensitive uniqueness for all writers.
CREATE UNIQUE INDEX organizations_slug_case_insensitive ON organizations (lower(slug));
