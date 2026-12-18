import { join } from 'node:path';
import { createContext, runInContext } from 'node:vm';

const context = createContext({});
for (const file of ['desket-core.js', 'pocket-host.js']) {
  const source = await Bun.file(join(import.meta.dir, '../app/src/main/assets', file)).text();
  runInContext(source, context);
}
const pack = await Bun.file(process.argv[2]).json();
const events = [];
let id = 0;
async function call(method: string, params = {}) {
  const packet = { id: ++id, method, params };
  const clock = { mono: id * 100, wall: Date.now() };
  const output = JSON.parse(await context.PocketHost.receive(packet, clock));
  const reply = output.packets.pop();
  if (reply.error || reply.id !== id) throw Error(reply.error ?? 'Missing host response');
  events.push(...output.packets.map((message: {params: object}) => message.params));
  return reply.result;
}
const { name } = await call('runtime.start', { pack, instanceId: 'android-import', assetRevision: 'a'.repeat(64) });
await call('runtime.save');
await call('role.touch', { x: .5, y: .5 });
const seated = await call('overlay.edge', { pose: 'sitting' });
if (seated.edgePose && events.at(-1)?.payload?.pose !== 'sitting') throw Error('Invalid edge pose');
await call('overlay.edge', { pose: null });
const opened = await call('wardrobe.open');
const alternative = opened.wardrobe.cards.find((card: {id: string; enabled: boolean; selected: boolean}) =>
  card.enabled && !card.selected && card.id.startsWith('outfit:'));
if (alternative) {
  const draft = await call('wardrobe.select', { id: alternative.id });
  if (draft.wardrobe.preview.outfit !== alternative.thumbnail.outfit || !draft.wardrobe.preview.layers.length) throw Error('Invalid preview');
  const applied = await call('wardrobe.confirm');
  if (applied.notice || applied.wardrobe.preview.outfit !== alternative.thumbnail.outfit) throw Error(applied.notice || 'Invalid outfit');
}
await call('wardrobe.close');
await call('runtime.close');
console.log(JSON.stringify({ name, events }));
