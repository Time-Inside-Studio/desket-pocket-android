import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const project = resolve(import.meta.dir, '..');
const worktree = process.argv.includes('--worktree');
const paths = process.argv.slice(2).filter(value => value !== '--worktree');
const core = resolve(paths[0] ?? join(project, '../desket-core'));
const desktop = resolve(paths[1] ?? join(project, '../desket-public'));
const trust = resolve(paths[2] ?? join(project, '../desket-trust'));
const assetRoot = join(project, 'app/src/main/assets');
const digest = (bytes: Uint8Array) => createHash('sha256').update(bytes).digest('hex');

function git(cwd: string, ...args: string[]) {
  const result = Bun.spawnSync(['git', ...args], { cwd, stderr: 'inherit' });
  if (result.exitCode !== 0) throw Error(`git ${args[0]} failed in ${cwd}`);
  return result.stdout;
}

const desktopCommit = git(desktop, 'rev-parse', 'HEAD').toString().trim();
const committed = JSON.parse(git(desktop, 'show', `${desktopCommit}:src/shared/core/snapshot.json`).toString());
const snapshot = worktree ? JSON.parse(await readFile(join(desktop, 'src/shared/core/snapshot.json'), 'utf8')) : committed;
const coreCommit: string = worktree ? git(core, 'rev-parse', 'HEAD').toString().trim() : committed.commit;
if (!/^[a-f0-9]{40}$/.test(coreCommit)) throw Error('Desktop must provide a committed Core snapshot');
const coreVersion: string = snapshot.version;
if (!coreVersion || coreVersion !== JSON.parse(git(core, 'show', `${coreCommit}:package.json`).toString()).version) {
  throw Error('Core version does not match the pinned commit');
}

const buildRoot = await mkdtemp(join(tmpdir(), 'desket-pocket-core-'));
try {
  const authority = await readFile(join(trust, 'authority.json'));
  const authoritySha256 = digest(authority);
  const sources = Object.entries<string>({ ...snapshot.sha256, 'index.ts': '', 'embedded.ts': '' });
  await Promise.all(sources.map(async ([file, sha256]) => {
    if (!/^[\w-]+\.ts$/.test(file)) throw Error(`Invalid source name ${file}`);
    const source = (worktree ? await readFile(join(core, 'src', file), 'utf8') : git(core, 'show', `${coreCommit}:src/${file}`).toString()).replaceAll('\r\n', '\n');
    if (sha256 && digest(Buffer.from(source)) !== sha256) throw Error(`Core source mismatch for ${file}`);
    await writeFile(join(buildRoot, file), source, 'utf8');
  }));
  const artifact = join(buildRoot, 'desket-core.js');
  const build = Bun.spawnSync([process.execPath, 'build', 'embedded.ts', '--target', 'browser', '--format', 'iife', '--outfile', artifact], { cwd: buildRoot, stdout: 'inherit', stderr: 'inherit' });
  if (build.exitCode !== 0) throw Error('Core bundle build failed');
  const bytes = await readFile(artifact);
  if (!snapshot.sha256['model-providers.ts']) throw Error('Update the pinned Core snapshot or use --worktree for the current protocol modules');
  const { modelProviders, modelProtocols } = await import(join(buildRoot, 'model-providers.ts'));
  await writeFile(join(assetRoot, 'desket-core.js'), bytes);
  await writeFile(join(assetRoot, 'authority.json'), authority);
  const development = worktree ? { worktreeSnapshot: digest(Buffer.from(JSON.stringify(snapshot))) } : {};
  await writeFile(join(assetRoot, 'vendor.json'), JSON.stringify({ coreVersion, coreCommit, desktopCommit, modelProviders, modelProtocols, ...development,
    coreSha256: digest(bytes), authoritySha256 }, null, 2) + '\n', 'utf8');
} finally {
  await rm(buildRoot, { recursive: true });
}
