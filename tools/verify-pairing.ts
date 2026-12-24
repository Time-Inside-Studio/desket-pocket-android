import { createRequire } from 'node:module';
import { mkdirSync, realpathSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';

const runtime = createRequire(join(process.argv[2], 'dist/runtime/platform/pocket-sync.cjs'));
const { boundCodeBytes } = runtime(join(process.argv[2], 'src/renderer/main/platform/bound-code.ts'));
const { createPocketSync } = runtime('./pocket-sync.cjs');
const { createPocketResources } = runtime('./pocket-resources.cjs');
const { createApplicationData } = runtime('./application-data.cjs');
const { createStaticPack } = runtime(join(process.argv[2], 'tools/create-character-pack.cts'));
const { SettingsRepository } = runtime('./settings-repository.cjs');
const { ProfileDatabase } = runtime('./profile-database.cjs');
const { SessionStore } = runtime('../session-store.cjs');
const characterId = 'test.role';
const key = randomBytes(32);
const workRoot = realpathSync(process.argv[3]);
const pkgRoot = join(workRoot, 'pkg-data');
mkdirSync(pkgRoot, { recursive: true });
const appData = createApplicationData({
  root: pkgRoot,
  hostVersion: '0.3.0-preview.8',
  empty: true,
  settings: { root: pkgRoot, core: () => ({ data: { groups: [], assets: [] }, revision: 'test' }) },
});
const packImage = join(workRoot, 'pixel.png');
writeFileSync(packImage, Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==', 'base64'));
const packSrc = join(workRoot, 'sample-role');
createStaticPack({ root: packSrc, image: packImage, characterId: 'test.stream.role', name: '流式角色' });
await appData.packageService.install((await appData.packageService.preview([{ folder: packSrc }])).token);
let resources: ReturnType<typeof createPocketResources> | undefined;

const repo = new SettingsRepository(workRoot, {
  library: { view: () => ({ items: [{ characterId, version: '1.0.0' }, { characterId: 'test.peer', version: '1.0.0' }] }), resolve: () => ({ manifest: { name: '角色' } }) },
  safeStorage: {
    isEncryptionAvailable: () => true,
    encryptString(value: string) {
      const nonce = randomBytes(12);
      const cipher = createCipheriv('aes-256-gcm', key, nonce);
      const data = Buffer.concat([cipher.update(value), cipher.final()]);
      return Buffer.concat([nonce, cipher.getAuthTag(), data]);
    },
    decryptString(value: Buffer) {
      const decipher = createDecipheriv('aes-256-gcm', key, value.subarray(0, 12));
      decipher.setAuthTag(value.subarray(12, 28));
      return Buffer.concat([decipher.update(value.subarray(28)), decipher.final()]).toString('utf8');
    },
  },
});
const { Store } = runtime('../shared-chat/store.cjs');
const { exchangeGroups } = runtime('./pocket-groups.cjs');
const chat = { store: new Store(workRoot) };
const sync = createPocketSync(repo, () => {}, { addresses: () => ['127.0.0.1'], local: (ip: string) => ip === '127.0.0.1', port: 0 }, {
  onDeviceEvent(peer: string, topic: string, body: string) {
    if (topic === 'gesture.wave') sync.sendEvent(peer, 'gesture.reply', body, 5000);
  },
  groups: (input: object) => exchangeGroups(repo, chat, input),
  resources: {
    handle(...args: unknown[]) {
      resources ??= createPocketResources({ packageService: appData.packageService });
      return resources.handle(...args);
    },
    handleObject(...args: unknown[]) {
      resources ??= createPocketResources({ packageService: appData.packageService });
      return resources.handleObject(...args);
    },
    handleFile(...args: unknown[]) {
      resources ??= createPocketResources({ packageService: appData.packageService });
      return resources.handleFile(...args);
    },
    stop() {
      resources?.stop();
      resources = undefined;
    },
  },
});
repo.database = new ProfileDatabase(join(workRoot, 'messages.db'));
const store = new SessionStore(repo.database, { ...repo.profiles.ensurePrimary(characterId).profile, name: '角色' });
store.append('default', ['user', 'assistant'].map((role, index) => ({ id: `pc${index}`, role, text: `电脑${index}`, time: index, channel: 'desktop' })));
const started = await sync.command('pocket-start', { address: '127.0.0.1' });
console.log(JSON.stringify(Array.from(boundCodeBytes(started.invite))));
for await (const line of console) {
  if (line === 'quit') break;
  if (line === 'confirm') {
    await sync.command('pocket-options', { scopes: ['model', 'credentials', 'messages', 'groups', 'summaries', 'memories', 'characters'], automatic: true });
    console.log('confirmed');
    continue;
  }
  if (line === 'clear') {
    store.clearAllMessages();
    console.log('cleared');
    continue;
  }
  const result = await sync.command('pocket-approve', { id: line });
  console.log(result.message);
}
sync.stop();
repo.database.close();
await appData.packageService.close();
appData.close();
