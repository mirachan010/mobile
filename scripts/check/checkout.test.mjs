// Nothing is built in a linked worktree on this Mac (scripts/check/run.sh, ADR-0012 §6), with a fake Gradle.
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { chmodSync, cpSync, mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';

test('only the main checkout builds, and CI builds anywhere', (t) => {
  const root = realpathSync(mkdtempSync(join(tmpdir(), 'mobile-checkout-')));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const main = join(root, 'main');
  const linked = join(root, 'linked');
  mkdirSync(join(main, 'app/and'), { recursive: true });
  const git = (...args) => execFileSync('git', ['-c', 'user.name=test', '-c', 'user.email=test@example.org',
    '-c', 'commit.gpgsign=false', ...args], { cwd: main });
  git('init', '--quiet');
  cpSync(new URL('.', import.meta.url), join(main, 'scripts/check'), { recursive: true });
  writeFileSync(join(main, 'app/and/gradlew'), '#!/bin/sh\necho built\n');
  chmodSync(join(main, 'app/and/gradlew'), 0o755);
  git('add', '.');
  git('commit', '-qm', 'test');
  git('worktree', 'add', '-q', '-b', 'other', linked);
  const build = (cwd, extra) => {
    const env = { ...process.env, MYCROBLOG_SLOT_DIR: join(root, 'seats'), MYCROBLOG_SLOT_WAIT: '0', ...extra };
    if (!extra) delete env.CI;
    return spawnSync('bash', ['scripts/check/run.sh', 'android-quick'], { cwd, env, encoding: 'utf8' });
  };
  assert.match(build(main).stdout, /built/);
  const refused = build(linked);
  assert.equal(refused.status, 1);
  assert.doesNotMatch(refused.stdout, /built/);
  assert.ok(refused.stderr.includes(`build in ${main}.`), refused.stderr);
  assert.match(build(linked, { CI: 'true' }).stdout, /built/);
});
