const BASE_PATH = "/api/game-configs";
const MAX_PACKAGE_BYTES = 96 * 1024 * 1024;
const MAX_TOTAL_STORAGE_BYTES = 768 * 1024 * 1024;
const KV_CHUNK_BYTES = 20 * 1024 * 1024;
const UPLOADS_PER_IP_PER_DAY = 3;
const GLOBAL_UPLOADS_PER_DAY = 16;
const MAX_UNCOMPRESSED_BYTES = 512 * 1024 * 1024;
const MAX_ENTRIES = 1024;
const MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
const ROLES = new Set(["vulkan", "opengl", "adrenotools", "direct3d", "dx12", "box64"]);
const TYPES = new Set(["BOX64", "TURNIP", "VIRGL", "DXVK", "VKD3D", "WINED3D", "ADRENOTOOLS_DRIVER", "VEGAS"]);
const SETTING_KEYS = new Set([
  "graphicsDriver", "graphicsDriverConfig", "dxwrapper", "dxwrapperConfig",
  "audioDriver", "audioDriverConfig", "wincomponents", "box64Version",
  "box64Preset", "box64RcEnabled",
]);
const WIN_COMPONENTS = ["direct3d", "directsound", "directmusic", "directshow", "directplay", "xaudio", "vcrun2005", "vcrun2010", "wmdecoder"];

class HttpError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

export async function handleGameConfigs(request, env, ctx) {
  const url = new URL(request.url);
  if (url.pathname !== BASE_PATH && !url.pathname.startsWith(BASE_PATH + "/")) return null;
  if (request.method === "OPTIONS") return withCors(new Response(null, { status: 204 }));
  try {
    if (!env.GAME_CONFIGS_KV || !env.GAME_CONFIGS_DB) throw new HttpError(503, "Game configuration storage is not configured");
    if (url.pathname === BASE_PATH && request.method === "GET") return await listConfigs(url, env);
    if (url.pathname === BASE_PATH && request.method === "POST") return await uploadConfig(request, env);
    if (url.pathname === BASE_PATH + "/admin/delete" && request.method === "POST") return await deleteConfig(request, env);
    const match = url.pathname.match(/^\/api\/game-configs\/([0-9a-fA-F-]{32,36})(\/download|\/delete)?$/);
    if (!match) throw new HttpError(404, "Not found");
    if (match[2] === "/download" && request.method === "GET") return await downloadConfig(match[1], env, ctx);
    if (match[2] === "/delete" && request.method === "POST") return await deleteOwnedConfig(request, match[1], env);
    if (!match[2] && request.method === "GET") return await getConfig(match[1], env);
    throw new HttpError(405, "Method not allowed");
  }
  catch (error) {
    const status = error instanceof HttpError ? error.status : 500;
    const message = error instanceof HttpError ? error.message : "Internal server error";
    return json({ error: message }, status);
  }
}

async function listConfigs(url, env) {
  const limit = Math.max(1, Math.min(100, Number(url.searchParams.get("limit") || 30) | 0));
  const query = (url.searchParams.get("q") || "").trim().slice(0, 120);
  const cursor = decodeCursor(url.searchParams.get("cursor"));
  const clauses = [];
  const values = [];
  if (query) {
    clauses.push("(game_name LIKE ?1 ESCAPE '\\' OR title LIKE ?1 ESCAPE '\\' OR executable LIKE ?1 ESCAPE '\\')");
    values.push("%" + query.replace(/[\\%_]/g, (m) => "\\" + m) + "%");
  }
  let cursorSql = "";
  if (cursor) {
    cursorSql = clauses.length ? " AND (created_at < ?2 OR (created_at = ?2 AND id < ?3))" : "WHERE (created_at < ?1 OR (created_at = ?1 AND id < ?2))";
    values.push(cursor.createdAt, cursor.id);
  }
  const where = clauses.length ? "WHERE " + clauses.join(" AND ") : "";
  const sql = `SELECT * FROM game_configs ${where}${cursorSql} ORDER BY created_at DESC, id DESC LIMIT ${limit + 1}`;
  const result = await env.GAME_CONFIGS_DB.prepare(sql).bind(...values).all();
  const rows = result.results || [];
  const hasMore = rows.length > limit;
  if (hasMore) rows.pop();
  const last = rows[rows.length - 1];
  return json({
    configs: rows.map(publicConfig),
    nextCursor: hasMore && last ? encodeCursor(last.created_at, last.id) : null,
  });
}

async function getConfig(id, env) {
  const row = await env.GAME_CONFIGS_DB.prepare("SELECT * FROM game_configs WHERE id = ?1").bind(id).first();
  if (!row) throw new HttpError(404, "Configuration not found");
  return json({ config: publicConfig(row) });
}

async function downloadConfig(id, env, ctx) {
  const row = await env.GAME_CONFIGS_DB.prepare("SELECT * FROM game_configs WHERE id = ?1").bind(id).first();
  if (!row) throw new HttpError(404, "Configuration not found");
  if (ctx && ctx.waitUntil) {
    ctx.waitUntil(env.GAME_CONFIGS_DB.prepare("UPDATE game_configs SET downloads = downloads + 1 WHERE id = ?1").bind(id).run());
  }
  const headers = new Headers({
    "Content-Type": "application/zip",
    "Content-Length": String(row.size),
    "Content-Disposition": `attachment; filename="game-config-${id}.wgc"`,
    "X-Game-Config-SHA256": row.sha256,
    "Cache-Control": "public, max-age=31536000, immutable",
    "X-Content-Type-Options": "nosniff",
  });
  return withCors(new Response(streamPackage(env, row.storage_prefix, row.chunk_count), { headers }));
}

function streamPackage(env, prefix, chunkCount) {
  let index = 0;
  return new ReadableStream({
    async pull(controller) {
      if (index >= chunkCount) {
        controller.close();
        return;
      }
      const data = await env.GAME_CONFIGS_KV.get(prefix + index, { type: "arrayBuffer" });
      if (!data) {
        controller.error(new Error("Package chunk is missing"));
        return;
      }
      controller.enqueue(new Uint8Array(data));
      index++;
    },
  });
}

async function deleteConfig(request, env) {
  const secret = env.GAME_CONFIG_ADMIN_SECRET;
  if (!secret) throw new HttpError(503, "Admin deletion is not configured");
  if (request.headers.get("X-Admin-Secret") !== secret) throw new HttpError(403, "Forbidden");
  const length = Number(request.headers.get("Content-Length") || 0);
  if (length < 2 || length > 4096) throw new HttpError(413, "Invalid deletion request");
  let body;
  try {
    body = await request.json();
  }
  catch {
    throw new HttpError(400, "Invalid deletion request");
  }
  validateId(body.id);
  const row = await env.GAME_CONFIGS_DB.prepare("SELECT storage_prefix, chunk_count FROM game_configs WHERE id = ?1").bind(body.id).first();
  if (!row) throw new HttpError(404, "Configuration not found");
  await deletePackage(env, row.storage_prefix, row.chunk_count);
  await env.GAME_CONFIGS_DB.prepare("DELETE FROM game_configs WHERE id = ?1").bind(body.id).run();
  return json({ success: true, id: body.id });
}

async function deleteOwnedConfig(request, id, env) {
  const deleteToken = request.headers.get("X-Game-Config-Delete-Token") || "";
  if (!/^[0-9a-f]{64}$/.test(deleteToken)) throw new HttpError(403, "Invalid ownership token");
  const row = await env.GAME_CONFIGS_DB.prepare(
    "SELECT storage_prefix, chunk_count, owner_token_hash FROM game_configs WHERE id = ?1"
  ).bind(id).first();
  if (!row) throw new HttpError(404, "Configuration not found");
  if (!row.owner_token_hash || !timingSafeEqual(row.owner_token_hash, await hashToken(deleteToken))) {
    throw new HttpError(403, "You can only delete configurations uploaded by this app installation");
  }
  await deletePackage(env, row.storage_prefix, row.chunk_count);
  await env.GAME_CONFIGS_DB.prepare("DELETE FROM game_configs WHERE id = ?1").bind(id).run();
  return json({ success: true, id });
}

async function hashToken(token) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let difference = 0;
  for (let i = 0; i < a.length; i++) difference |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return difference === 0;
}

async function uploadConfig(request, env) {
  const id = request.headers.get("Idempotency-Key") || "";
  validateId(id);
  const suppliedHash = (request.headers.get("X-Game-Config-SHA256") || "").toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(suppliedHash)) throw new HttpError(400, "Invalid package SHA-256");
  const deleteToken = request.headers.get("X-Game-Config-Delete-Token") || "";
  if (!/^[0-9a-f]{64}$/.test(deleteToken)) throw new HttpError(400, "Invalid upload ownership token");
  const ownerTokenHash = await hashToken(deleteToken);
  const existing = await env.GAME_CONFIGS_DB.prepare("SELECT id, sha256, owner_token_hash FROM game_configs WHERE id = ?1").bind(id).first();
  if (existing) {
    if (existing.sha256 !== suppliedHash) throw new HttpError(409, "This upload ID is already used by a different package");
    if (existing.owner_token_hash && existing.owner_token_hash !== ownerTokenHash) {
      throw new HttpError(409, "This upload belongs to a different owner token");
    }
    return json({ success: true, id, duplicate: true }, 200);
  }

  const length = Number(request.headers.get("Content-Length") || 0);
  if (!Number.isSafeInteger(length) || length < 32 || length > MAX_PACKAGE_BYTES) throw new HttpError(413, "Invalid or excessive package size");
  if (!request.body) throw new HttpError(400, "Missing package body");
  const suppliedMetadata = decodeMetadata(request.headers.get("X-Game-Config-Metadata"));
  if (suppliedMetadata.id !== id || suppliedMetadata.sha256 !== suppliedHash || suppliedMetadata.size !== length) {
    throw new HttpError(400, "Upload metadata does not match the request");
  }
  const storage = await env.GAME_CONFIGS_DB.prepare("SELECT COALESCE(SUM(size), 0) AS total_size FROM game_configs").first();
  if (Number(storage?.total_size || 0) + length > MAX_TOTAL_STORAGE_BYTES) throw new HttpError(507, "Community storage limit reached");
  await consumeRateLimit(request, env);

  const storagePrefix = `package:${id}:${crypto.randomUUID()}:`;
  let chunkCount = 0;
  try {
    chunkCount = await storePackage(env, request.body, storagePrefix, length);
    const manifest = await inspectZip(env, storagePrefix, length);
    const metadata = metadataFromManifest(manifest, length, suppliedHash);
    for (const field of ["schemaVersion", "id", "gameName", "title", "author", "notes", "createdAt", "executable", "graphicsSummary", "dxSummary", "componentCount"]) {
      if (suppliedMetadata[field] !== metadata[field]) throw new HttpError(400, `Upload metadata mismatch: ${field}`);
    }
    const raced = await env.GAME_CONFIGS_DB.prepare("SELECT id, sha256, owner_token_hash FROM game_configs WHERE id = ?1").bind(id).first();
    if (raced) {
      await deletePackage(env, storagePrefix, chunkCount);
      if (raced.sha256 === suppliedHash
        && (!raced.owner_token_hash || raced.owner_token_hash === ownerTokenHash)) {
        return json({ success: true, id, duplicate: true }, 200);
      }
      throw new HttpError(409, "This upload ID is already used by a different package");
    }
    await env.GAME_CONFIGS_DB.prepare(`INSERT INTO game_configs (
      id, created_at, title, game_name, executable, author, notes, graphics_summary,
      dx_summary, component_count, storage_prefix, chunk_count, size, sha256, owner_token_hash, downloads
    ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, 0)`).bind(
      id, metadata.createdAt, metadata.title, metadata.gameName, metadata.executable,
      metadata.author, metadata.notes, metadata.graphicsSummary, metadata.dxSummary,
      metadata.componentCount, storagePrefix, chunkCount, length, suppliedHash, ownerTokenHash,
    ).run();
    return json({ success: true, id }, 201);
  }
  catch (error) {
    await deletePackage(env, storagePrefix, chunkCount || Math.ceil(length / KV_CHUNK_BYTES));
    throw error;
  }
}

async function storePackage(env, body, prefix, expectedLength) {
  const reader = body.getReader();
  const chunk = new Uint8Array(KV_CHUNK_BYTES);
  let used = 0;
  let total = 0;
  let chunkIndex = 0;
  const flush = async () => {
    if (used === 0) return;
    await env.GAME_CONFIGS_KV.put(prefix + chunkIndex, chunk.slice(0, used).buffer);
    chunkIndex++;
    used = 0;
  };
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > expectedLength || total > MAX_PACKAGE_BYTES) throw new HttpError(413, "Package exceeds the declared size");
    let offset = 0;
    while (offset < value.byteLength) {
      const copied = Math.min(value.byteLength - offset, KV_CHUNK_BYTES - used);
      chunk.set(value.subarray(offset, offset + copied), used);
      used += copied;
      offset += copied;
      if (used === KV_CHUNK_BYTES) await flush();
    }
  }
  await flush();
  if (total !== expectedLength || chunkIndex === 0) throw new HttpError(400, "Stored package size mismatch");
  return chunkIndex;
}

async function deletePackage(env, prefix, chunkCount) {
  if (!prefix) return;
  for (let i = 0; i < chunkCount; i++) await env.GAME_CONFIGS_KV.delete(prefix + i);
}

async function consumeRateLimit(request, env) {
  const ip = request.headers.get("CF-Connecting-IP") || "unknown";
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode("game-config-upload:" + ip));
  const ipKey = [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
  const windowStart = Date.now() - Date.now() % 86400000;
  const limits = [
    { key: "global", maximum: GLOBAL_UPLOADS_PER_DAY },
    { key: "ip:" + ipKey, maximum: UPLOADS_PER_IP_PER_DAY },
  ];
  const rows = [];
  for (const limit of limits) {
    const row = await env.GAME_CONFIGS_DB.prepare("SELECT window_start, count FROM game_config_rate_limits WHERE key = ?1").bind(limit.key).first();
    if (row && row.window_start === windowStart && row.count >= limit.maximum) {
      throw new HttpError(429, "Daily upload limit reached; try again later");
    }
    rows.push(row && row.window_start === windowStart ? row : null);
  }
  for (let i = 0; i < limits.length; i++) {
    const limit = limits[i];
    if (rows[i] == null) {
      await env.GAME_CONFIGS_DB.prepare("INSERT OR REPLACE INTO game_config_rate_limits(key, window_start, count) VALUES (?1, ?2, 1)").bind(limit.key, windowStart).run();
    }
    else {
      await env.GAME_CONFIGS_DB.prepare("UPDATE game_config_rate_limits SET count = count + 1 WHERE key = ?1").bind(limit.key).run();
    }
  }
  await env.GAME_CONFIGS_DB.prepare("DELETE FROM game_config_rate_limits WHERE window_start < ?1").bind(windowStart - 7 * 86400000).run();
}

async function inspectZip(env, prefix, packageSize) {
  const cache = new Map();
  const tailLength = Math.min(packageSize, 65557);
  const tail = await readRange(env, prefix, packageSize - tailLength, tailLength, cache);
  let eocd = -1;
  for (let i = tail.length - 22; i >= 0; i--) {
    if (u32(tail, i) === 0x06054b50) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) throw new HttpError(400, "Invalid ZIP package");
  const entriesCount = u16(tail, eocd + 10);
  const centralSize = u32(tail, eocd + 12);
  const centralOffset = u32(tail, eocd + 16);
  if (entriesCount < 1 || entriesCount > MAX_ENTRIES || centralSize > 4 * 1024 * 1024
    || centralOffset + centralSize > packageSize || u16(tail, eocd + 4) !== 0 || u16(tail, eocd + 6) !== 0) {
    throw new HttpError(400, "Unsupported ZIP directory");
  }
  const central = await readRange(env, prefix, centralOffset, centralSize, cache);
  const entries = new Map();
  let offset = 0;
  let totalUncompressed = 0;
  for (let i = 0; i < entriesCount; i++) {
    if (offset + 46 > central.length || u32(central, offset) !== 0x02014b50) throw new HttpError(400, "Invalid ZIP entry");
    const flags = u16(central, offset + 8);
    const method = u16(central, offset + 10);
    const compressedSize = u32(central, offset + 20);
    const size = u32(central, offset + 24);
    const nameLength = u16(central, offset + 28);
    const extraLength = u16(central, offset + 30);
    const commentLength = u16(central, offset + 32);
    const localOffset = u32(central, offset + 42);
    if (offset + 46 + nameLength + extraLength + commentLength > central.length) throw new HttpError(400, "Invalid ZIP entry length");
    const name = decodeUtf8(central.subarray(offset + 46, offset + 46 + nameLength));
    if ((flags & 1) || !isSafeEntryName(name) || entries.has(name.toLowerCase()) || localOffset >= centralOffset) {
      throw new HttpError(400, "Unsafe or duplicate ZIP entry");
    }
    if (method !== 0 && method !== 8) throw new HttpError(400, "Unsupported ZIP compression");
    totalUncompressed += size;
    if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) throw new HttpError(400, "Package expands beyond the allowed size");
    entries.set(name.toLowerCase(), { name, method, compressedSize, size, localOffset });
    offset += 46 + nameLength + extraLength + commentLength;
  }
  const manifestEntry = entries.get("manifest.json");
  if (!manifestEntry || manifestEntry.size > MAX_MANIFEST_BYTES || manifestEntry.compressedSize > MAX_MANIFEST_BYTES + 1024) {
    throw new HttpError(400, "Missing or excessive package manifest");
  }
  for (const entry of entries.values()) {
    if (entry.name !== "manifest.json" && !entry.name.startsWith("payloads/")) throw new HttpError(400, "Undeclared package entry");
  }
  const manifestBytes = await readZipEntry(env, prefix, manifestEntry, cache);
  let manifest;
  try {
    manifest = JSON.parse(decodeUtf8(manifestBytes));
  }
  catch {
    throw new HttpError(400, "Invalid package manifest JSON");
  }
  validateManifest(manifest);
  const declared = declaredPayloads(manifest);
  for (const entry of entries.values()) {
    if (entry.name !== "manifest.json" && !declared.has(entry.name)) throw new HttpError(400, "Undeclared package payload");
  }
  for (const name of declared) {
    const entry = entries.get(name.toLowerCase());
    if (!entry) throw new HttpError(400, "Missing package payload");
    const descriptor = findPayloadDescriptor(manifest, name);
    if (entry.size !== descriptor.size) throw new HttpError(400, "Payload size does not match the ZIP directory");
  }
  return manifest;
}

async function readZipEntry(env, prefix, entry, cache) {
  const local = await readRange(env, prefix, entry.localOffset, 30, cache);
  if (u32(local, 0) !== 0x04034b50) throw new HttpError(400, "Invalid local ZIP header");
  const dataOffset = entry.localOffset + 30 + u16(local, 26) + u16(local, 28);
  const compressed = await readRange(env, prefix, dataOffset, entry.compressedSize, cache);
  if (entry.method === 0) {
    if (compressed.length !== entry.size) throw new HttpError(400, "Invalid stored entry size");
    return compressed;
  }
  const stream = new Blob([compressed]).stream().pipeThrough(new DecompressionStream("deflate-raw"));
  return readLimited(stream, MAX_MANIFEST_BYTES);
}

async function readRange(env, prefix, offset, length, cache) {
  if (offset < 0 || length < 0) throw new HttpError(400, "Invalid ZIP range");
  if (length === 0) return new Uint8Array(0);
  const firstChunk = Math.floor(offset / KV_CHUNK_BYTES);
  const lastChunk = Math.floor((offset + length - 1) / KV_CHUNK_BYTES);
  const result = new Uint8Array(length);
  let written = 0;
  for (let index = firstChunk; index <= lastChunk; index++) {
    let data = cache.get(index);
    if (!data) {
      data = await env.GAME_CONFIGS_KV.get(prefix + index, { type: "arrayBuffer" });
      if (!data) throw new HttpError(400, "Package range is unavailable");
      cache.set(index, data);
    }
    const bytes = new Uint8Array(data);
    const chunkStart = index * KV_CHUNK_BYTES;
    const from = Math.max(0, offset - chunkStart);
    const to = Math.min(bytes.length, offset + length - chunkStart);
    if (from >= to) throw new HttpError(400, "Package range is incomplete");
    result.set(bytes.subarray(from, to), written);
    written += to - from;
  }
  if (written !== length) throw new HttpError(400, "Package range is incomplete");
  return result;
}

async function readLimited(stream, maximum) {
  const reader = stream.getReader();
  const chunks = [];
  let total = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > maximum) {
      await reader.cancel();
      throw new HttpError(400, "Manifest expands beyond the allowed size");
    }
    chunks.push(value);
  }
  const result = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    result.set(chunk, offset);
    offset += chunk.length;
  }
  return result;
}

export function validateManifest(manifest) {
  if (!manifest || typeof manifest !== "object" || Array.isArray(manifest)) throw new HttpError(400, "Invalid manifest");
  if (manifest.schemaVersion !== 1) throw new HttpError(400, "Unsupported package schema");
  validateId(manifest.id);
  checkText(manifest.gameName, 120, false, false);
  checkText(manifest.title, 120, false, false);
  checkText(manifest.author, 60, true, false);
  checkText(manifest.notes, 2000, true, true);
  if (typeof manifest.executable !== "string" || !/^[^\\\/:*?"<>|\r\n]{1,180}\.exe$/i.test(manifest.executable)) {
    throw new HttpError(400, "Invalid executable name");
  }
  if (!Number.isSafeInteger(manifest.createdAt) || manifest.createdAt <= 0 || manifest.createdAt > Date.now() + 300000) {
    throw new HttpError(400, "Invalid creation time");
  }
  validateSettings(manifest.settings);
  if (!Array.isArray(manifest.components) || manifest.components.length > 16) throw new HttpError(400, "Invalid component list");
  const roles = new Set();
  for (const component of manifest.components) {
    if (!component || !ROLES.has(component.role) || roles.has(component.role) || !TYPES.has(component.type)) {
      throw new HttpError(400, "Invalid component role or type");
    }
    roles.add(component.role);
    validateIdentifier(component.identifier);
    if (typeof component.builtIn !== "boolean" || component.builtIn === Boolean(component.payload)) {
      throw new HttpError(400, "Invalid component payload state");
    }
    if (!component.builtIn) validatePayloadDescriptor(component);
    validateComponentRole(component, manifest.settings);
  }
  if (!roles.has("direct3d") || !roles.has("dx12") || !roles.has("box64")) throw new HttpError(400, "Required components are missing");
  const graphics = manifest.settings.graphicsDriver.split(",");
  if (graphics[0] === "turnip" && !roles.has("vulkan")) throw new HttpError(400, "Turnip payload is missing");
  if (["vortek", "panvk"].includes(graphics[0]) && !roles.has("adrenotools")) throw new HttpError(400, "Vortek driver payload is missing");
  if (graphics[1] === "virgl" && !roles.has("opengl")) throw new HttpError(400, "VirGL payload is missing");
  if ((manifest.settings.box64Preset === "CUSTOM") !== Boolean(manifest.box64PresetData)) throw new HttpError(400, "Invalid custom preset state");
  if (manifest.box64PresetData) validatePreset(manifest.box64PresetData);
  if (manifest.settings.box64RcEnabled !== Boolean(manifest.box64Rc)) throw new HttpError(400, "Invalid box64rc state");
  if (manifest.box64Rc) validateRc(manifest.box64Rc);
  if (manifest.vegasConfig) {
    if (manifest.settings.dxwrapper !== "vegas") throw new HttpError(400, "Unexpected Vegas config");
    validatePayloadDescriptor(manifest.vegasConfig);
    if (manifest.vegasConfig.format !== "text") throw new HttpError(400, "Invalid Vegas config format");
  }
}

function validateSettings(settings) {
  if (!settings || typeof settings !== "object" || Array.isArray(settings)) throw new HttpError(400, "Missing settings");
  for (const key of Object.keys(settings)) if (!SETTING_KEYS.has(key)) throw new HttpError(400, "Unsupported shared setting");
  for (const key of SETTING_KEYS) if (!Object.hasOwn(settings, key)) throw new HttpError(400, `Missing setting: ${key}`);
  for (const [key, value] of Object.entries(settings)) {
    if (key === "box64RcEnabled") {
      if (typeof value !== "boolean") throw new HttpError(400, "Invalid box64rc state");
    }
    else checkText(value, 16384, true, false);
  }
  const graphics = settings.graphicsDriver.split(",");
  const vulkan = new Set(["turnip", "vortek", "panvk", "llvmpipe"]);
  const opengl = new Set(["zink", "virgl", "gladio", "llvmpipe"]);
  if (graphics.length !== 2 || !vulkan.has(graphics[0]) || !opengl.has(graphics[1])) throw new HttpError(400, "Invalid graphics drivers");
  if (!["dxvk", "wined3d", "vegas"].includes(settings.dxwrapper)) throw new HttpError(400, "Invalid Direct3D wrapper");
  if (!["alsa", "pulseaudio"].includes(settings.audioDriver)) throw new HttpError(400, "Invalid audio driver");
  if (settings.box64Preset !== "CUSTOM"
    && !/^(STABILITY|CONSERVATIVE|INTERMEDIATE|PERFORMANCE|PERFORMANCE_MALI|EXTREME|UNITY|UNITY_MONO_BLEEDING_EDGE|DENUVO)$/.test(settings.box64Preset)) {
    throw new HttpError(400, "Invalid Box64 preset");
  }
  const components = parseKeyValues(settings.wincomponents);
  if (Object.keys(components).length !== WIN_COMPONENTS.length || WIN_COMPONENTS.some((key) => !["0", "1"].includes(components[key]))) {
    throw new HttpError(400, "Invalid Windows components");
  }
  const direct3dConfig = settings.dxwrapperConfig.split("|")[0];
  if (/(^|,)configFile=/.test(direct3dConfig)) throw new HttpError(400, "Local paths are not portable");
}

function validateComponentRole(component, settings) {
  let valid = false;
  if (component.role === "vulkan") valid = component.type === "TURNIP";
  if (component.role === "opengl") valid = component.type === "VIRGL";
  if (component.role === "adrenotools") valid = component.type === "ADRENOTOOLS_DRIVER";
  if (component.role === "dx12") valid = component.type === "VKD3D";
  if (component.role === "box64") valid = component.type === "BOX64";
  if (component.role === "direct3d") {
    valid = (settings.dxwrapper === "dxvk" && component.type === "DXVK")
      || (settings.dxwrapper === "wined3d" && component.type === "WINED3D")
      || (settings.dxwrapper === "vegas" && component.type === "VEGAS");
  }
  if (!valid) throw new HttpError(400, "Component type does not match its role");
  if (!component.builtIn) {
    const validFormat = component.type === "ADRENOTOOLS_DRIVER"
      ? component.format === "driver-zip" : ["wcp", "tzst"].includes(component.format);
    if (!validFormat) throw new HttpError(400, "Invalid component format");
  }
}

function validatePreset(data) {
  checkText(data.name, 80, false, false);
  if (!data.vars || typeof data.vars !== "object" || Array.isArray(data.vars) || Object.keys(data.vars).length > 256) {
    throw new HttpError(400, "Invalid Box64 preset values");
  }
  for (const [name, value] of Object.entries(data.vars)) {
    if (!/^BOX64_[A-Z0-9_]+$/.test(name) || typeof value !== "string" || value.length > 512 || /[|,\r\n]/.test(value)) {
      throw new HttpError(400, "Invalid Box64 preset value");
    }
  }
}

function validateRc(data) {
  checkText(data.name, 80, false, true);
  if (!Array.isArray(data.groups) || data.groups.length > 512) throw new HttpError(400, "Invalid box64rc groups");
  for (const group of data.groups) {
    checkText(group.name, 160, true, true);
    if (typeof group.enabled !== "boolean" || !Array.isArray(group.items) || group.items.length > 1024) {
      throw new HttpError(400, "Invalid box64rc group");
    }
    for (const item of group.items) {
      if (typeof item.processName !== "string" || !item.processName || item.processName.length > 260 || /[\\/\[\]\r\n]/.test(item.processName)) {
        throw new HttpError(400, "Invalid box64rc process name");
      }
      if (!item.vars || typeof item.vars !== "object" || Array.isArray(item.vars) || Object.keys(item.vars).length > 512) {
        throw new HttpError(400, "Invalid box64rc values");
      }
      for (const [name, value] of Object.entries(item.vars)) {
        if (!/^BOX64_[A-Z0-9_]+$/.test(name) || typeof value !== "string" || value.length > 4096 || /[\r\n]/.test(value)) {
          throw new HttpError(400, "Invalid box64rc value");
        }
      }
    }
  }
}

function declaredPayloads(manifest) {
  const result = new Set();
  for (const component of manifest.components) if (component.payload) addDeclared(result, component);
  if (manifest.vegasConfig) addDeclared(result, manifest.vegasConfig);
  return result;
}

function addDeclared(result, descriptor) {
  if (!descriptor.payload.startsWith("payloads/") || result.has(descriptor.payload)) throw new HttpError(400, "Invalid payload declaration");
  result.add(descriptor.payload);
}

function findPayloadDescriptor(manifest, name) {
  for (const component of manifest.components) if (component.payload === name) return component;
  if (manifest.vegasConfig && manifest.vegasConfig.payload === name) return manifest.vegasConfig;
  throw new HttpError(400, "Payload descriptor not found");
}

function validatePayloadDescriptor(descriptor) {
  if (!isSafeEntryName(descriptor.payload) || !Number.isSafeInteger(descriptor.size)
    || descriptor.size < 0 || descriptor.size > MAX_UNCOMPRESSED_BYTES || !/^[0-9a-f]{64}$/i.test(descriptor.sha256)) {
    throw new HttpError(400, "Invalid payload descriptor");
  }
}

function metadataFromManifest(manifest, size, sha256) {
  const graphicsNames = { turnip: "Turnip", vortek: "Vortek", panvk: "PanVK", llvmpipe: "LLVMPipe", zink: "Zink", virgl: "VirGL", gladio: "Gladio" };
  const dxNames = { dxvk: "DXVK", wined3d: "WineD3D", vegas: "Vegas" };
  const graphics = manifest.settings.graphicsDriver.split(",");
  return {
    schemaVersion: 1,
    id: manifest.id,
    gameName: manifest.gameName,
    title: manifest.title,
    author: manifest.author,
    notes: manifest.notes,
    createdAt: manifest.createdAt,
    executable: manifest.executable,
    graphicsSummary: `${graphicsNames[graphics[0]]} / ${graphicsNames[graphics[1]]}`,
    dxSummary: `${dxNames[manifest.settings.dxwrapper]} + VKD3D`,
    componentCount: manifest.components.length,
    size,
    sha256,
  };
}

function decodeMetadata(encoded) {
  if (!encoded || encoded.length > 32768) throw new HttpError(400, "Missing or excessive upload metadata");
  try {
    const normalized = encoded.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(encoded.length / 4) * 4, "=");
    const binary = atob(normalized);
    const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
    const metadata = JSON.parse(decodeUtf8(bytes));
    if (!metadata || typeof metadata !== "object") throw new Error();
    return metadata;
  }
  catch {
    throw new HttpError(400, "Invalid upload metadata");
  }
}

function publicConfig(row) {
  return {
    id: row.id,
    createdAt: row.created_at,
    title: row.title,
    gameName: row.game_name,
    executable: row.executable,
    author: row.author,
    notes: row.notes,
    graphicsSummary: row.graphics_summary,
    dxSummary: row.dx_summary,
    componentCount: row.component_count,
    size: row.size,
    sha256: row.sha256,
    downloads: row.downloads,
  };
}

function encodeCursor(createdAt, id) {
  return btoa(JSON.stringify([createdAt, id])).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function decodeCursor(value) {
  if (!value) return null;
  try {
    const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
    const [createdAt, id] = JSON.parse(atob(normalized));
    if (!Number.isSafeInteger(createdAt)) throw new Error();
    validateId(id);
    return { createdAt, id };
  }
  catch {
    throw new HttpError(400, "Invalid cursor");
  }
}

function parseKeyValues(value) {
  const result = {};
  for (const part of value.split(",")) {
    const index = part.indexOf("=");
    if (index <= 0) continue;
    result[part.slice(0, index)] = part.slice(index + 1);
  }
  return result;
}

function checkText(value, maximum, allowEmpty, multiline) {
  if (typeof value !== "string" || value.length > maximum || (!allowEmpty && !value.trim())) throw new HttpError(400, "Invalid public text");
  const pattern = multiline ? /[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]/ : /[\x00-\x1F\x7F]/;
  if (pattern.test(value)) throw new HttpError(400, "Control characters are not allowed");
}

function validateIdentifier(identifier) {
  if (typeof identifier !== "string" || !identifier || identifier.length > 160 || [".", ".."].includes(identifier)
    || /[\\/\x00-\x1F\x7F]/.test(identifier)) throw new HttpError(400, "Invalid component identifier");
}

function validateId(id) {
  if (typeof id !== "string" || !/^[0-9a-fA-F-]{32,36}$/.test(id)) throw new HttpError(400, "Invalid configuration ID");
}

export function isSafeEntryName(name) {
  if (typeof name !== "string" || !name || name.length > 512 || name.startsWith("/") || /[\\:\x00-\x1F\x7F]/.test(name)) return false;
  return !name.split("/").some((part) => part === "." || part === "..");
}

function decodeUtf8(bytes) {
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  }
  catch {
    throw new HttpError(400, "Invalid UTF-8 in package");
  }
}

function u16(bytes, offset) {
  return bytes[offset] | (bytes[offset + 1] << 8);
}

function u32(bytes, offset) {
  return (bytes[offset] | (bytes[offset + 1] << 8) | (bytes[offset + 2] << 16) | (bytes[offset + 3] << 24)) >>> 0;
}

function json(body, status = 200) {
  return withCors(new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  }));
}

function withCors(response) {
  response.headers.set("Access-Control-Allow-Origin", "https://winlator-frost.tanakorn-website.workers.dev");
  response.headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  response.headers.set("Access-Control-Allow-Headers", "Content-Type, Idempotency-Key, X-Game-Config-Metadata, X-Game-Config-SHA256, X-Game-Config-Delete-Token, X-Admin-Secret");
  response.headers.set("Vary", "Origin");
  response.headers.set("X-Content-Type-Options", "nosniff");
  return response;
}
