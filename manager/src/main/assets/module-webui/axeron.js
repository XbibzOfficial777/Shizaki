// axeron.js - the AxManager WebUI helper, served by Shizaki.
//
// Wraps the window.Axeron object Shizaki provides into promises, the same
// shape AxManager's own helper offers. Commands run as shell through
// Shizaki under the module gate (module on, Full access, trusted or
// declared bridge).

let callbackSeq = 0;

export function exec(command, options = {}) {
  return new Promise((resolve) => {
    const name = `__shizaki_axeron_${Date.now()}_${callbackSeq++}`;
    window[name] = (errno, stdout, stderr) => {
      delete window[name];
      resolve({ errno, stdout, stderr });
    };
    Axeron.exec(command, JSON.stringify(options ?? {}), name);
  });
}

export function toast(message) { Axeron.toast(String(message)); }
