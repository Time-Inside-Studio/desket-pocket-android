import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { createContext, runInContext } from 'node:vm';
import { expect, test } from 'bun:test';

const root = join(import.meta.dir, '../app/src/main/assets');
const bytes = (file: string) => readFileSync(join(root, file));
const document = (file: string) => JSON.parse(bytes(file).toString('utf8'));
const vendor = document('vendor.json');
const desktop = join(import.meta.dir, '../../desket-public');
const fixture = (file: string) => {
  const result = Bun.spawnSync(['git', 'show', `${vendor.desktopCommit}:docs/package-examples/character/payload/${file}.json`], { cwd: desktop, stderr: 'inherit' });
  if (result.exitCode !== 0) throw Error(`Cannot load desktop fixture ${file}`);
  return JSON.parse(result.stdout.toString('utf8'));
};
const pack = Object.fromEntries(Object.entries({ manifest: 'character-pack', appearance: 'appearance',
  appearanceRules: 'appearance-rules', profile: 'profile', persona: 'persona', behavior: 'behavior',
  interactionRules: 'interaction-rules' }).map(([key, file]) => [key, fixture(file)]));

function boot() {
  const context = createContext({});
  for (const file of ['desket-core.js', 'pocket-host.js']) runInContext(bytes(file).toString('utf8'), context);
  let id = 0;
  const wall = new Date(2026, 11, 17, 13).getTime();
  return async (method: string, params: object = {}, transport?: (request: any) => object) => {
    const request = { method, params, id: ++id };
    const source = `PocketHost.receive(${JSON.stringify(request)},${JSON.stringify({ wall: wall + 20 * id, mono: 20 * id })})`;
    let output = JSON.parse(await runInContext(source, context));
    if (output.transport) {
      expect(transport).toBeDefined();
      output = JSON.parse(await runInContext(`PocketHost.transportResult(${JSON.stringify({ body: transport!(output.transport) })})`, context));
    }
    const reply = output.packets.at(-1);
    expect(reply.id).toBe(id);
    if (reply.error) throw Error(reply.error);
    const events = output.packets.slice(0, -1).map((packet: { method: string; params: object }) => {
      expect(packet.method).toBe('presentation.event');
      return packet.params;
    });
    return { view: reply.result, save: output.save, events };
  };
}

test('embedded core matches the pinned bundle digest', () => {
  const sha = (file: string) => createHash('sha256').update(bytes(file)).digest('hex');
  expect(sha('desket-core.js')).toBe(vendor.coreSha256);
});

test('desktop sections use Core drafts, session rules, memory, events and worldbook validation', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'android-sections', assetRevision: 'public-package-sha256' });
  const chat = await call('chat.send', { text: '第一轮' });
  const first = chat.view.session.id;
  expect(chat.view.session.title).toBe('第一轮');
  const next = await call('session.create', { title: '工作日志' });
  const second = next.view.session.id;
  expect(second).not.toBe(first);
  expect(next.view.messages).toBeEmpty();
  expect((await call('session.update', { id: second, patch: { pinned: true, memoryPolicy: 'isolated' } })).view.session).toMatchObject({ pinned: true, memoryPolicy: 'isolated' });
  expect((await call('session.select', { id: first })).view.messages).toHaveLength(2);
  expect((await call('session.delete', { id: second })).view.sessions).toHaveLength(1);

  const wardrobe = await call('wardrobe.open');
  expect(wardrobe.view.wardrobe.cards).toContainEqual(expect.objectContaining({ id: 'outfit:base' }));
  const expression = await call('wardrobe.tab', { tab: 'expression' });
  const option = expression.view.wardrobe.cards.find((item: {id:string}) => item.id === 'expression:amused');
  await call('wardrobe.select', { id: option.id });
  expect((await call('wardrobe.preview', { enabled: true })).events[0].kind).toBe('describe');
  expect((await call('wardrobe.confirm')).save.state.settings.expression).toBe('amused');
  expect((await call('wardrobe.close')).view.wardrobe).toBeNull();

  const memory = await call('memory.add', { text: '我喜欢拿铁咖啡', pinned: true });
  const memoryId = memory.view.memories[0].id;
  expect((await call('memory.list', { query: '咖啡' })).view.memories[0]).toMatchObject({ id: memoryId, pinned: true });
  expect((await call('memory.update', { id: memoryId, text: '我喜欢热咖啡', pinned: false })).view.memories[0])
    .toMatchObject({ id: memoryId, pinned: false, text: '我喜欢热咖啡' });
  expect((await call('memory.delete', { id: memoryId })).view.memories).toBeEmpty();
  const reminder = await call('event.save', { title: '生日', when: '2026-12-20T18:00', remindMinutes: 60, enabled: true });
  expect(reminder.view.reminders[0]).toMatchObject({ title: '生日', time: Date.parse('2026-12-20T17:00:00+08:00') });
  expect((await call('event.delete', { id: reminder.view.events[0].id })).view.reminders).toBeEmpty();

  const book = await call('book.save', { title: '附近咖啡店', content: '店名叫纸月亮', keywords: ['咖啡'], always: false, enabled: true });
  expect((await call('book.entry', { id: book.view.book.entries[0].id })).view.selectedEntry.content).toBe('店名叫纸月亮');
  await call('model.settings', { enabled: true, model: 'desket-example', memoryModel: 'summarizer' });
  const response = (text: string) => ({ choices: [{ message: { content: text }, finish_reason: 'stop' }] });
  const online = await call('chat.send', { text: '我常喝咖啡。' }, body => {
    expect(body.model).toBe('desket-example');
    expect(body.messages.some((message: { content: string }) => message.content.includes('纸月亮'))).toBe(true);
    return response('我们聊聊咖啡吧。');
  });
  const sourceId = online.save.companion.pending[0].id;
  const extracted = await call('memory.extract', {}, body => {
    expect(body.model).toBe('summarizer');
    return response(JSON.stringify({ memories: [{ sourceId, quote: '我常喝咖啡', text: '用户常喝咖啡', importance: 3, topics: ['咖啡'] }] }));
  });
  expect(extracted.view.memories[0].text).toBe('用户常喝咖啡');
  expect(extracted.view.memorySettings.pending).toBe(0);
});

test('Android host restores care and whole turns and drives an ordered native scene', async () => {
  const call = boot();
  const params = { pack, instanceId: 'android-test', assetRevision: 'public-package-sha256' };
  const start = await call('runtime.start', params);
  expect(start.events[0]).toMatchObject({ protocolVersion: 1, generation: params.instanceId, seq: 1, kind: 'describe',
    payload: { version: 1, assets: ['body'], layers: [0], width: 100, height: 100 } });

  const touch = await call('role.touch', { x: .5, y: .5 });
  expect(touch.view.status).toBe('我在听。');
  expect(touch.events[0]).toMatchObject({ seq: 2, kind: 'plan', payload: { baseSeq: 1, version: 1 } });
  const fed = await call('role.action', { action: 'feed' });
  expect(fed.view.hunger).toBeGreaterThan(start.view.hunger);
  const chat = await call('chat.send', { text: '你好' });
  expect(chat.save.sessions[0].messages.map((row: { role: string }) => row.role)).toEqual(['user', 'assistant']);
  expect(chat.view.messages[0].text).toBe('你好');
  expect((await call('chat.send', { text: '  ' })).view.notice).not.toBe('');
  expect((await call('runtime.activity', { active: false })).events[0]).toMatchObject({ kind: 'activity', payload: { active: false } });
  expect((await call('runtime.activity', { active: true })).events.map((event: {kind:string}) => event.kind)).toEqual(['activity', 'plan']);
  expect((await call('presentation.resync')).events[0]).toMatchObject({ kind: 'resync', payload: { active: true, frame: { version: 1 } } });

  const close = await call('runtime.close');
  const restored = await boot()('runtime.start', { ...params, instanceId: 'android-restored', saved: close.save });
  expect(restored.view.messages).toEqual(chat.view.messages);
  expect(restored.view.hunger).toBeCloseTo(close.save.state.hunger, 3);
  expect(restored.events[0]).toMatchObject({ seq: 1, generation: 'android-restored', kind: 'describe' });
});

test('sync exchanges full personal data only for the selected role and retains conversations', async () => {
  const call = boot();
  const params = { pack, instanceId: 'peer', assetRevision: 'peer' };
  await call('runtime.start', params);
  const first = await call('chat.send', { text: '保存本机聊天' });
  const { characterId, packageVersion: version } = pack.manifest;
  const scope = { kind: 'preferences', characterId, version };
  const value = { address: '朋友', relationship: '同学', catchphrase: '嗯', notes: '散步' };
  await expect(call('sync.apply', { scope: { ...scope, version: '0.0.0-test' }, value })).rejects.toThrow();
  await expect(call('sync.apply', { scope, value: { ...value, extra: 'secret' } })).rejects.toThrow();
  const applied = await call('sync.apply', { scope, value });
  expect(applied.save.state.character).toEqual(value);
  expect((await call('sync.read', { scope })).view).toEqual({ value });
  const world = { ...scope, kind: 'worldbook' };
  const book = (await call('sync.read', { scope: world })).view.value;
  book.entries.push({ id: 'desktop', title: '咖啡', content: '店名叫纸月亮', enabled: true, always: true, keywords: [], priority: 1 });
  await expect(call('sync.apply', { scope: world, value: { ...book, characterId: 'other.role' } })).rejects.toThrow();
  const received = await call('sync.apply', { scope: world, value: book });
  expect(received.save.book).toEqual(book);
  const reopened = boot();
  const restored = await reopened('runtime.start', { ...params, saved: received.save });
  expect(restored.view.messages).toEqual(first.view.messages);
  expect((await reopened('sync.read', { scope: world })).view.value).toEqual(book);
  expect((await reopened('sync.read', { scope })).view.value).toEqual(value);
});

test('quick actions use the same rest toggle and session after hiding and restoring', async () => {
  const call = boot();
  const start = await call('runtime.start', { pack, instanceId: 'quick-menu', assetRevision: 'test' });
  const rest = await call('role.action', { action: 'rest' });
  expect(rest.view.sleeping).toBe(!start.view.sleeping);
  await call('runtime.activity', { active: false });
  const restored = await call('runtime.activity', { active: true });
  expect(restored.view.sleeping).toBe(rest.view.sleeping);
  const wake = await call('role.action', { action: 'rest' });
  expect(wake.view.sleeping).toBe(start.view.sleeping);
  const reply = await call('chat.send', { text: '一起看看风景吧。' });
  expect(reply.view.session.id).toBe(start.view.session.id);
  expect(reply.view.replyId).not.toBe(wake.view.replyId);
  expect(reply.view.messages.at(-1).role).toBe('assistant');
});

test('pose regions, repeated touches and authored reactions drive the character', async () => {
  const variant = structuredClone(pack);
  variant.appearance.composition.poses.standing.contentTop = .2;
  variant.appearance.composition.poses.standing.runtimeEyes = { neutral: 'body', happy: 'body' };
  variant.behavior.touch.crown = [{ text: '嗯？', emotion: 'amused' }];
  const call = boot();
  await call('runtime.start', { pack: variant, instanceId: 'touch-test', assetRevision: 'touch' });
  expect((await call('role.touch', { x: .5, y: .1 })).events).toBeEmpty();
  const head = await call('role.touch', { x: .5, y: .3 });
  expect(head.save.state.recentTouch.part).toBe('crown');
  expect(head.events[0].payload.nativeAnimation.expression.enter).toBe('amused');
  expect(head.events[0].payload.nativeAnimation.speechAnimation).toBe('');
  await call('role.touch', { x: .5, y: .3 });
  expect((await call('role.touch', { x: .5, y: .3 })).view.status).toBe('听见了。');
  const torso = await call('role.touch', { x: .5, y: .65 });
  expect(torso.save.state.recentTouch).toMatchObject({ part: 'torso', count: 1 });
  expect(torso.view.replyId).not.toBe(head.view.replyId);
});

test('a layered package sends reusable expressions and alternate outfits to the Player', async () => {
  const variant = structuredClone(pack);
  const { assets, poses } = variant.appearance.composition;
  assets.coat = { ...assets.body, file: 'coat.png' };
  assets.mouth = { ...assets.body, file: 'mouth.png', order: 20 };
  assets.open = { ...assets.mouth, file: 'open.png' };
  poses.standing.bodies.coat = { default: 'coat' };
  poses.standing.runtimeMouths.neutral = ['mouth','open','open'];
  variant.appearanceRules.outfitNames.coat = '外套';
  const call = boot();
  const start = await call('runtime.start', { pack: variant, instanceId: 'android-art', assetRevision: 'layered-package' });
  expect(start.events[0].payload.assets).toContain('open');
  const touch = await call('role.touch', { x: .5, y: .5 });
  expect(touch.events[0].payload.nativeAnimation.expression).toMatchObject({ speaking: true, segments: [{ start: 0, end: 4 }] });
  const opened = await call('wardrobe.open');
  expect(opened.view.wardrobe.cards.find((card: {id: string}) => card.id === 'outfit:coat').thumbnail.assets).toContain('coat');
  const selected = await call('wardrobe.select', { id: 'outfit:coat' });
  expect(selected.view.wardrobe.preview.assets).toContain('coat');
  expect(selected.events).toBeEmpty();
  expect(selected.save).toBeUndefined();
  const preview = await call('wardrobe.preview', { enabled: true });
  expect(preview.events[0].payload.assets).toContain('coat');
  expect(preview.save).toBeUndefined();
  const released = await call('wardrobe.preview', { enabled: false });
  expect(released.events[0].payload.assets).not.toContain('coat');
  expect(released.view.wardrobe.draft.dirty).toBe(true);
  expect(released.save).toBeUndefined();
  const apply = await call('wardrobe.confirm');
  expect(apply.save.state.settings.outfit).toBe('coat');
});
