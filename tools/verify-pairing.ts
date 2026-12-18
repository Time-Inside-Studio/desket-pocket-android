import { createRequire } from 'node:module';
import { join } from 'node:path';
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';

const runtime = createRequire(join(process.argv[2], 'dist/runtime/platform/pocket-sync.cjs'));
const { boundCodeBytes } = runtime(join(process.argv[2], 'src/renderer/main/platform/bound-code.ts'));
const { createPocketSync } = runtime('./pocket-sync.cjs');
const { SettingsRepository } = runtime('./settings-repository.cjs');
const { ProfileDatabase } = runtime('./profile-database.cjs');
const { SessionStore } = runtime('../session-store.cjs');
const characterId = 'test.role';
const key = randomBytes(32);
const repo = new SettingsRepository(process.argv[3], {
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
const chat = { store: new Store(process.argv[3]) };
const sync = createPocketSync(repo, () => {}, { addresses: () => ['127.0.0.1'], local: (ip: string) => ip === '127.0.0.1', port: 0 }, {
  groups: (input: object) => exchangeGroups(repo, chat, input),
});
repo.database = new ProfileDatabase(join(process.argv[3], 'messages.db'));
const store = new SessionStore(repo.database, { ...repo.profiles.ensurePrimary(characterId).profile, name: '角色' });
store.append('default', ['user', 'assistant'].map((role, index) => ({ id: `pc${index}`, role, text: `电脑${index}`, time: index, channel: 'desktop' })));
const started = await sync.command('pocket-start', { address: '127.0.0.1' });
console.log(JSON.stringify(Array.from(boundCodeBytes(started.invite))));
for await (const line of console) {
  if (line === 'quit') break;
  if (line === 'confirm') {
    await sync.command('pocket-options', { scopes: ['model', 'messages', 'groups', 'summaries', 'memories'], automatic: true });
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
