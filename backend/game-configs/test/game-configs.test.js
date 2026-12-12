import test from "node:test";
import assert from "node:assert/strict";
import { isSafeEntryName, validateManifest } from "../src/game-configs.js";

function validManifest() {
  return {
    schemaVersion: 1,
    id: "7b9b13e4-2150-4e0f-b1f4-99d4f2b98f61",
    gameName: "Example Game",
    title: "Example settings",
    author: "User",
    notes: "First line\nSecond line",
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

test("accepts a valid built-in component configuration", () => {
  assert.doesNotThrow(() => validateManifest(validManifest()));
});

test("rejects unrelated settings and local paths", () => {
  const settings = validManifest();
  settings.settings.envVars = "SECRET=value";
  assert.throws(() => validateManifest(settings), /Unsupported shared setting/);

  const localPath = validManifest();
  localPath.settings.dxwrapperConfig = "version=2.4.1,configFile=/storage/emulated/0/dxvk.conf|version=2.14.1";
  assert.throws(() => validateManifest(localPath), /Local paths/);
});

test("requires payloads for custom components", () => {
  const manifest = validManifest();
  manifest.components[0] = { role: "vulkan", type: "TURNIP", identifier: "custom", builtIn: false };
  assert.throws(() => validateManifest(manifest), /payload state/);
});

test("validates component roles and required dependencies", () => {
  const wrongType = validManifest();
  wrongType.components[0].type = "DXVK";
  assert.throws(() => validateManifest(wrongType), /does not match/);

  const missing = validManifest();
  missing.components.pop();
  assert.throws(() => validateManifest(missing), /Required components/);
});

test("accepts custom preset and box64rc definitions", () => {
  const manifest = validManifest();
  manifest.settings.box64Preset = "CUSTOM";
  manifest.settings.box64RcEnabled = true;
  manifest.box64PresetData = { name: "Custom", vars: { BOX64_DYNAREC_BIGBLOCK: "2" } };
  manifest.box64Rc = {
    id: 0,
    name: "Game profile",
    groups: [{
      name: "Default",
      desc: "",
      enabled: true,
      items: [{ processName: "game.exe", desc: "", vars: { BOX64_DYNAREC_SAFEFLAGS: "1" } }],
    }],
  };
  assert.doesNotThrow(() => validateManifest(manifest));
});

test("rejects unsafe ZIP entry names", () => {
  assert.equal(isSafeEntryName("payloads/component-0.tzst"), true);
  assert.equal(isSafeEntryName("../outside"), false);
  assert.equal(isSafeEntryName("payloads/../../outside"), false);
  assert.equal(isSafeEntryName("/absolute"), false);
  assert.equal(isSafeEntryName("payloads\\windows"), false);
  assert.equal(isSafeEntryName("C:/windows"), false);
});
