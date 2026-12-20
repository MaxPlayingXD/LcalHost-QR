-- Ejecuta este script una sola vez en el SQL Studio del proyecto que alojará el chat.
-- No borres estas tablas mientras quieras conservar cuentas, mensajes y perfiles.

CREATE TABLE IF NOT EXISTS chat_messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL,
  username TEXT NOT NULL,
  avatar_file TEXT,
  attachment_file TEXT,
  text TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_chat_messages_created
ON chat_messages(created_at);

CREATE TABLE IF NOT EXISTS chat_profiles (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL UNIQUE,
  avatar_file TEXT
);

CREATE INDEX IF NOT EXISTS idx_chat_profiles_user
ON chat_profiles(user_id);
