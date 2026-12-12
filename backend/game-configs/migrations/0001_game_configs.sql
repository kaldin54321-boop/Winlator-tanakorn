CREATE TABLE IF NOT EXISTS game_configs (
    id TEXT PRIMARY KEY,
    created_at INTEGER NOT NULL,
    title TEXT NOT NULL,
    game_name TEXT NOT NULL,
    executable TEXT NOT NULL,
    author TEXT NOT NULL DEFAULT '',
    notes TEXT NOT NULL DEFAULT '',
    graphics_summary TEXT NOT NULL,
    dx_summary TEXT NOT NULL,
    component_count INTEGER NOT NULL,
    storage_prefix TEXT NOT NULL UNIQUE,
    chunk_count INTEGER NOT NULL,
    size INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    downloads INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_game_configs_created
    ON game_configs(created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_game_configs_game
    ON game_configs(game_name COLLATE NOCASE);

CREATE TABLE IF NOT EXISTS game_config_rate_limits (
    key TEXT PRIMARY KEY,
    window_start INTEGER NOT NULL,
    count INTEGER NOT NULL
);
