import { createRequire } from 'node:module';
import { join } from 'node:path';
import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto';

const runtime = createRequire(join(process.argv[2], 'dist/runtime/platform/pocket-sync.cjs'));
const { createPocketSync } = runtime('./pocket-sync.cjs');
const { SettingsRepository } = runtime('./settings-repository.cjs');
const key = randomBytes(32);
const repo = new SettingsRepository(process.argv[3], {
  library: { view: () => ({ items: [] }) },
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
const sync = createPocketSync(repo, () => {}, { addresses: () => ['127.0.0.1'], local: (ip: string) => ip === '127.0.0.1', port: 0 });
const started = await sync.command('pocket-start', { address: '127.0.0.1' });
console.log(started.invite);
for await (const line of console) {
  if (line === 'quit') break;
  const result = await sync.command('pocket-approve', { id: line });
  console.log(result.message);
}
sync.stop();
