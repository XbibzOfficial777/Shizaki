// kernelsu.js - the KernelSU WebUI helper, served by Shizaki.
//
// The same functions as KernelSU's `kernelsu` npm package, wrapping the
// window.ksu object Shizaki provides: exec and spawn as promises/events,
// the rest as thin calls. Commands run as shell through Shizaki under the
// module gate (module on, Full access, trusted or declared bridge).

let callbackSeq = 0;
function callbackName(prefix) {
  return `__shizaki_${prefix}_${Date.now()}_${callbackSeq++}`;
}

export function exec(command, options = {}) {
  return new Promise((resolve) => {
    const name = callbackName("exec");
    window[name] = (errno, stdout, stderr) => {
      delete window[name];
      resolve({ errno, stdout, stderr });
    };
    ksu.exec(command, JSON.stringify(options ?? {}), name);
  });
}

class Emitter {
  constructor() { this.listeners = {}; }
  on(event, listener) {
    (this.listeners[event] ??= []).push(listener);
    return this;
  }
  emit(event, data) {
    for (const listener of this.listeners[event] ?? []) listener(data);
  }
}

export function spawn(command, args = [], options = {}) {
  if (!Array.isArray(args)) { options = args; args = []; }
  const child = new Emitter();
  child.stdout = new Emitter();
  child.stderr = new Emitter();
  const name = callbackName("spawn");
  window[name] = child;
  const originalEmit = child.emit.bind(child);
  child.emit = (event, data) => {
    originalEmit(event, data);
    if (event === "exit") delete window[name];
  };
  ksu.spawn(command, JSON.stringify(args), JSON.stringify(options ?? {}), name);
  return child;
}

export function toast(message) { ksu.toast(String(message)); }
export function fullScreen(enable) { ksu.fullScreen(!!enable); }
export function enableEdgeToEdge(enable) { ksu.enableInsets(!!enable); }
export function exit() { ksu.exit(); }

export function moduleInfo() {
  try { return JSON.parse(ksu.moduleInfo()); } catch { return {}; }
}

export function listPackages(type) {
  try { return JSON.parse(ksu.listPackages(type ?? "all")); } catch { return []; }
}

export function getPackagesInfo(packages) {
  try { return JSON.parse(ksu.getPackagesInfo(JSON.stringify(packages ?? []))); }
  catch { return []; }
}
