import test from "node:test";
import assert from "node:assert/strict";
import { handleGameConfigs } from "../src/game-configs.js";

const encoder = new TextEncoder();

function manifest() {
  return {
    schemaVersion: 1,
    id: "7b9b13e4-2150-4e0f-b1f4-99d4f2b98f61",
    gameName: "Example Game",
    title: "Example settings",
    author: "User",
    notes: "",
    createdAt: Date.now(),
    executable: "game.exe",
    settings: {
      graphicsDriver: "turnip,zink",
      graphicsDriverConfig: "version=26.3.0|",
      dxwrapper: "dxvk",
      dxwrapperConfig: "version=2.4.1|version=2.14.1",
      audioDriver: "alsa",
      audioDriverConfig: "",
      wincomponents: "direct3d=1,directsound=1,directmusic=1,directshow=0,directplay=0,xaudio=1,vcrun2005=0,vcrun2010=1,wmdecoder=1",
      box64Version: "0.4.4",
      box64Preset: "PERFORMANCE",
      box64RcEnabled: false,
    },
    components: [
      { role: "vulkan", type: "TURNIP", identifier: "26.3.0", builtIn: true },
      { role: "direct3d", type: "DXVK", identifier: "2.4.1", builtIn: true },
      { role: "dx12", type: "VKD3D", identifier: "2.14.1", builtIn: true },
      { role: "box64", type: "BOX64", identifier: "0.4.4", builtIn: true },
    ],
  };
}

class MemoryKv {
  objects = new Map();

  async put(key, body) {
    let bytes;
    if (body instanceof ArrayBuffer) bytes = new Uint8Array(body);
    else if (ArrayBuffer.isView(body)) bytes = new Uint8Array(body.buffer, body.byteOffset, body.byteLength);
    else bytes = new Uint8Array(await new Response(body).arrayBuffer());
    this.objects.set(key, bytes.slice());
  }

  async get(key) {
    const bytes = this.objects.get(key);
    return bytes ? bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) : null;
  }

  async delete(key) {
    this.objects.delete(key);
  }
}

class MemoryDb {
  rows = new Map();

  prepare(sql) {
    let values = [];
    const db = this;
    const statement = {
      bind(...bound) {
        values = bound;
        return statement;
      },
      async first() {
        if (sql.includes("FROM game_config_rate_limits")) return null;
        if (sql.includes("SELECT id, sha256 FROM game_configs")) {
          const row = db.rows.get(values[0]);
          return row ? { id: row.id, sha256: row.sha256 } : null;
        }
        return db.rows.get(values[0]) || null;
      },
      async run() {
        if (sql.includes("INSERT INTO game_configs")) {
          if (db.rows.has(values[0])) throw new Error("UNIQUE constraint failed");
          db.rows.set(values[0], {
            id: values[0], created_at: values[1], title: values[2], game_name: values[3],
            executable: values[4], author: values[5], notes: values[6], graphics_summary: values[7],
            dx_summary: values[8], component_count: values[9], storage_prefix: values[10],
            chunk_count: values[11], size: values[12], sha256: values[13],
            owner_token_hash: values[14], downloads: 0,
          });
        }
        if (sql.includes("DELETE FROM game_configs")) {
          db.rows.delete(values[0]);
        }
        if (sql.includes("UPDATE game_configs SET downloads")) {
          const row = db.rows.get(values[0]);
          if (row) row.downloads++;
        }
        return { success: true };
      },
      async all() {
        return { results: [...db.rows.values()] };
      },
    };
    return statement;
  }
}

async function deflate(bytes) {
  const stream = new Blob([bytes]).stream().pipeThrough(new CompressionStream("deflate-raw"));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

function u16(value) {
  return Uint8Array.of(value & 255, (value >>> 8) & 255);
}

function u32(value) {
  return Uint8Array.of(value & 255, (value >>> 8) & 255, (value >>> 16) & 255, (value >>> 24) & 255);
}

function concat(parts) {
  const result = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
  let offset = 0;
  for (const part of parts) {
    result.set(part, offset);
    offset += part.length;
  }
  return result;
}

async function zipManifest(data) {
  const name = encoder.encode("manifest.json");
  const source = encoder.encode(JSON.stringify(data));
  const compressed = await deflate(source);
  const local = concat([
    u32(0x04034b50), u16(20), u16(0x800), u16(8), u16(0), u16(0), u32(0),
    u32(compressed.length), u32(source.length), u16(name.length), u16(0), name, compressed,
  ]);
  const central = concat([
    u32(0x02014b50), u16(20), u16(20), u16(0x800), u16(8), u16(0), u16(0), u32(0),
    u32(compressed.length), u32(source.length), u16(name.length), u16(0), u16(0),
    u16(0), u16(0), u32(0), u32(0), name,
  ]);
  const eocd = concat([
    u32(0x06054b50), u16(0), u16(0), u16(1), u16(1), u32(central.length),
    u32(local.length), u16(0),
  ]);
  return concat([local, central, eocd]);
}

test("publishes a deflated configuration package through the worker", async () => {
  const data = manifest();
  const zip = await zipManifest(data);
  const kv = new MemoryKv();
  const db = new MemoryDb();
  const sha256 = "a".repeat(64);
  const deleteToken = "b".repeat(64);
  const metadata = {
    ...data,
    graphicsSummary: "Turnip / Zink",
    dxSummary: "DXVK + VKD3D",
    componentCount: 4,
    size: zip.length,
    sha256,
  };
  const request = new Request("https://example.com/api/game-configs", {
    method: "POST",
    headers: {
      "Content-Type": "application/zip",
      "Content-Length": String(zip.length),
      "Idempotency-Key": data.id,
      "X-Game-Config-SHA256": sha256,
      "X-Game-Config-Delete-Token": deleteToken,
      "X-Game-Config-Metadata": btoa(JSON.stringify(metadata)),
    },
    body: zip,
  });
  const response = await handleGameConfigs(request, { GAME_CONFIGS_KV: kv, GAME_CONFIGS_DB: db }, {});
  assert.equal(response.status, 201);
  assert.equal(db.rows.size, 1);
  assert.equal(db.rows.get(data.id).executable, "game.exe");
  assert.equal([...kv.objects.keys()].some((key) => key.startsWith(`package:${data.id}:`)), true);

  const env = { GAME_CONFIGS_KV: kv, GAME_CONFIGS_DB: db };
  const listResponse = await handleGameConfigs(new Request("https://example.com/api/game-configs?limit=100"), env, {});
  const list = await listResponse.json();
  assert.equal(listResponse.status, 200);
  assert.equal(list.configs.length, 1);
  assert.equal(list.configs[0].id, data.id);
  assert.equal(list.configs[0].sha256, sha256);

  const downloadResponse = await handleGameConfigs(
    new Request(`https://example.com/api/game-configs/${data.id}/download`), env, { waitUntil() {} });
  assert.equal(downloadResponse.status, 200);
  assert.equal(downloadResponse.headers.get("X-Game-Config-SHA256"), sha256);
  assert.deepEqual(new Uint8Array(await downloadResponse.arrayBuffer()), zip);

  const wrongDelete = await handleGameConfigs(new Request(
    `https://example.com/api/game-configs/${data.id}/delete`,
    { method: "POST", headers: { "X-Game-Config-Delete-Token": "c".repeat(64) } }), env, {});
  assert.equal(wrongDelete.status, 403);

  const deleteResponse = await handleGameConfigs(new Request(
    `https://example.com/api/game-configs/${data.id}/delete`,
    { method: "POST", headers: { "X-Game-Config-Delete-Token": deleteToken } }), env, {});
  assert.equal(deleteResponse.status, 200);
  assert.equal(db.rows.size, 0);
  assert.equal([...kv.objects.keys()].filter((key) => key.startsWith(`package:${data.id}:`)).length, 0);
});
