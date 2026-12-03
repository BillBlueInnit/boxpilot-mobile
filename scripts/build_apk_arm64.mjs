#!/usr/bin/env node
// Fast incremental single-ABI (arm64-v8a) release APK build for phones & tablets.
//
//   npm run apk            # incremental Rust arm64-v8a + Gradle arm64-v8a APK
//   npm run apk:js         # skip cargo-ndk when only TS/JS/Kotlin changed
//
// Never passes `--clean` to Expo prebuild, keeping CMake/Ninja, Gradle build
// cache, R8, and Rust target caches warm across builds.

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const isWin = process.platform === 'win32';
const skipRust = process.argv.includes('--skip-rust');

function firstExisting(candidates) {
  for (const p of candidates) {
    if (p && fs.existsSync(p)) return p;
  }
  return null;
}

function newestSubdir(parent) {
  if (!parent || !fs.existsSync(parent)) return null;
  const dirs = fs
    .readdirSync(parent, { withFileTypes: true })
    .filter((d) => d.isDirectory())
    .map((d) => d.name)
    .sort()
    .reverse();
  return dirs.length > 0 ? path.join(parent, dirs[0]) : null;
}

const sdk =
  firstExisting([
    process.env.ANDROID_HOME,
    process.env.ANDROID_SDK_ROOT,
    isWin && process.env.LOCALAPPDATA ? path.join(process.env.LOCALAPPDATA, 'Android', 'Sdk') : null,
    isWin ? 'D:\\workspace\\language-files\\android-sdk' : null,
    path.join(os.homedir(), 'Library', 'Android', 'sdk'),
    path.join(os.homedir(), 'Android', 'Sdk'),
  ]) ?? '';

const ndk =
  firstExisting([process.env.ANDROID_NDK_HOME, newestSubdir(sdk ? path.join(sdk, 'ndk') : null)]) ?? '';

const javaHome =
  firstExisting([
    process.env.JAVA_HOME,
    isWin ? newestSubdir('D:\\workspace\\language-files\\jdks') : null,
  ]) ?? '';

const env = {
  ...process.env,
  NODE_ENV: 'production',
  ...(sdk ? { ANDROID_HOME: sdk, ANDROID_SDK_ROOT: sdk } : {}),
  ...(ndk ? { ANDROID_NDK_HOME: ndk } : {}),
  ...(javaHome ? { JAVA_HOME: javaHome } : {}),
};

function run(cmd, args, cwd = root) {
  console.log(`\n> ${[cmd, ...args].join(' ')}`);
  execFileSync(cmd, args, {
    cwd,
    env,
    stdio: 'inherit',
    shell: isWin && /\.(cmd|bat)$/i.test(cmd),
  });
}

// 1. Incremental Rust JNI build for arm64-v8a only.
const jniArm64 = path.join(root, 'modules', 'boxpilot-core', 'android', 'src', 'main', 'jniLibs', 'arm64-v8a', 'libboxpilot_bridge.so');
if (!skipRust || !fs.existsSync(jniArm64)) {
  if (!ndk) {
    console.error('ANDROID_NDK_HOME not found. Set ANDROID_NDK_HOME or ANDROID_HOME.');
    process.exit(1);
  }
  run(
    'cargo',
    [
      'ndk',
      '-t',
      'arm64-v8a',
      '--platform',
      '29',
      '-o',
      path.join(root, 'modules', 'boxpilot-core', 'android', 'src', 'main', 'jniLibs'),
      'build',
      '--release',
    ],
    path.join(root, 'rust'),
  );
} else {
  console.log('Skipping Rust build (--skip-rust).');
}

// 2. Generate android/ once if missing (never --clean!).
const androidDir = path.join(root, 'android');
const gradlew = path.join(androidDir, isWin ? 'gradlew.bat' : 'gradlew');
if (!fs.existsSync(gradlew)) {
  run(isWin ? 'npx.cmd' : 'npx', ['expo', 'prebuild', '--platform', 'android', '--no-install']);
}

// Keep versionName in android/app/build.gradle synced with app.json without wiping caches.
const appJson = JSON.parse(fs.readFileSync(path.join(root, 'app.json'), 'utf8'));
const appVersion = appJson.expo?.version;
const appBuildGradle = path.join(androidDir, 'app', 'build.gradle');
if (appVersion && fs.existsSync(appBuildGradle)) {
  const before = fs.readFileSync(appBuildGradle, 'utf8');
  const after = before.replace(/versionName\s+"[^"]+"/, `versionName "${appVersion}"`);
  if (after !== before) fs.writeFileSync(appBuildGradle, after);
}

// 3. On Windows, keep CMake object paths short so Ninja never hits MAX_PATH (260 chars).
const gradleArgs = [];
if (isWin) {
  const drive = path.parse(root).root.replace(/\\+$/, '');
  const initScript = path.join(os.tmpdir(), 'boxpilot-short-cxx.gradle');
  fs.writeFileSync(
    initScript,
    `allprojects { p ->
    def shortDir = file("${drive}/c/\${Math.abs(p.name.hashCode()) % 997}")
    def configure = {
        p.android.externalNativeBuild.cmake.buildStagingDirectory = shortDir
        p.android.defaultConfig.externalNativeBuild.cmake.arguments "-DCMAKE_OBJECT_PATH_MAX=240"
    }
    p.plugins.withId("com.android.library", configure)
    p.plugins.withId("com.android.application", configure)
}
`,
  );
  gradleArgs.push('--init-script', initScript);
}

gradleArgs.push('assembleRelease', '-PreactNativeArchitectures=arm64-v8a', '--build-cache', '--console=plain');
run(gradlew, gradleArgs, androidDir);

const apkPath = path.join(androidDir, 'app', 'build', 'outputs', 'apk', 'release', 'app-arm64-v8a-release.apk');
if (fs.existsSync(apkPath)) {
  const mb = (fs.statSync(apkPath).size / (1024 * 1024)).toFixed(2);
  console.log(`\nBuilt APK (${mb} MB): ${apkPath}`);
}
