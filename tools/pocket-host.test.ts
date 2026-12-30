import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { createContext, runInContext } from 'node:vm';
import { expect, test } from 'bun:test';

const root = join(import.meta.dir, '../app/src/main/assets');
const bytes = (file: string) => readFileSync(join(root, file));
const document = (file: string) => JSON.parse(bytes(file).toString('utf8'));
const vendor = document('vendor.json');
const desktop = existsSync(join(import.meta.dir, '../../desket-public'))
  ? join(import.meta.dir, '../../desket-public')
  : join(import.meta.dir, '../../desket');
const fixture = (file: string) => {
  const result = Bun.spawnSync(['git', 'show', `${vendor.desktopCommit}:docs/package-examples/character/payload/${file}.json`], { cwd: desktop, stderr: 'inherit' });
  if (result.exitCode !== 0) throw Error(`Cannot load desktop fixture ${file}`);
  return JSON.parse(result.stdout.toString('utf8'));
};
const pack = Object.fromEntries(Object.entries({ manifest: 'character-pack', appearance: 'appearance',
  appearanceRules: 'appearance-rules', profile: 'profile', persona: 'persona', behavior: 'behavior',
  interactionRules: 'interaction-rules' }).map(([key, file]) => [key, fixture(file)]));

function boot(now?: () => number, deliver?: (delay: number) => boolean) {
  const context = createContext({});
  for (const file of ['desket-core.js', 'pocket-host.js']) runInContext(bytes(file).toString('utf8'), context);
  let id = 0;
  let revision: number | undefined;
  const wall = new Date(2026, 11, 17, 13).getTime();
  return async (method: string, params: object = {}, transport?: (request: any, push: (value: string) => string) => object) => {
    if (method === 'runtime.start') revision = (params as {revision?: number}).revision;
    const request = { method, params, id: ++id };
    const source = `PocketHost.receive(${JSON.stringify(request)},${JSON.stringify({ wall: now?.() ?? wall + 20 * id, mono: 20 * id, revision })})`;
    let output = JSON.parse(await runInContext(source, context));
    let attempts = 0;
    while (output.transport || output.deliveryMs) {
      if (output.deliveryMs) {
        const superseded = deliver?.(output.deliveryMs) === false;
        output = JSON.parse(await runInContext('PocketHost.transportResult(' + JSON.stringify({superseded}) + ')', context));
        continue;
      }
      expect(++attempts).toBeLessThanOrEqual(2);
      expect(transport).toBeDefined();
      let time = wall + 20 * id;
      const push = (value: string) => runInContext(`PocketHost.transportDelta(${JSON.stringify(value)},${time += 60})`, context);
      const body = transport!(output.transport, push);
      output = JSON.parse(await runInContext(`PocketHost.transportResult(${JSON.stringify((body as {superseded?:boolean}).superseded ? {superseded:true} : { body })})`, context));
    }
    const reply = output.packets.at(-1);
    expect(reply.id).toBe(id);
    if (reply.error) throw Error(reply.error);
    const events = output.packets.slice(0, -1).map((packet: { method: string; params: object }) => {
      expect(packet.method).toBe('presentation.event');
      return packet.params;
    });
    if (output.save?.storage === 'sqlite-v1') revision = output.save.revision + 1;
    return { view: reply.result, save: output.save, events };
  };
}

function clothingPack() {
  const variant = structuredClone(pack);
  const rules = variant.appearanceRules;
  const art = variant.appearance.composition;
  rules.poseNames.sitting = '坐下';
  rules.restrictedOutfits = ['private'];
  for (const [id, label] of Object.entries({ suit: '西装', private: '限定装' })) {
    rules.outfitNames[id] = label;
    art.assets[id] = { ...art.assets.body, file: id + '.png', outfit: id, restricted: id === 'private' };
    art.poses.standing.bodies[id] = { default: id };
  }
  art.assets.eyes = { ...art.assets.body, file: 'eyes.png', order: 12 };
  art.poses.standing.runtimeEyes.neutral = 'eyes';
  art.poses.sitting = structuredClone(art.poses.standing);
  return variant;
}

const onlineModel = { enabled: true, model: 'offline-test' };

test('text-only conversation writes the same profile without opening a presentation stream', async () => {
  const chat = boot();
  const options = { pack, assetRevision: '1', modelSettings: onlineModel };
  const initial = await chat('runtime.start', { ...options, instanceId: 'text', textOnly: true });
  expect(initial.events).toEqual([]);
  expect((await chat('session.create', { title: '单聊' })).events).toEqual([]);
  const sent = await chat('chat.send', { text: '在吗？' }, () => ({
    ...completion('在这里。'), usage: { input_tokens: 12345, output_tokens: 1234 },
  }));
  expect(sent.view.messages.at(-1).usage).toEqual({ prompt_tokens: 12345, completion_tokens: 1234, total_tokens: 13579 });
  expect(sent.events).toEqual([]);
  expect(sent.view.messages.at(-1).text).toBe('在这里。');
  const companion = boot();
  const restored = await companion('runtime.start', { ...options, instanceId: 'pet', saved: sent.save });
  expect(restored.events[0].kind).toBe('describe');
  expect(restored.view.messages).toEqual(sent.view.messages);
  const direct = await companion('chat.send', { text: '你好', textOnly: true }, () => completion('你好。'));
  expect(direct.events).toEqual([]);
  expect(direct.view.replyId).toBe(restored.view.replyId);
  expect(direct.view.messages.at(-1).text).toBe('你好。');
});

test('profile sync round trips care, memories, events, summaries and wardrobe while preserving privacy', async () => {
  const call = boot();
  const options = { pack, instanceId: 'profile', assetRevision: '1' };
  await call('runtime.start', options);
  await call('memory.add', { text: '喜欢海风' });
  await call('event.save', { title: '生日', when: '2027-01-01T10:00' });
  for (const kind of ['care', 'memories', 'events', 'summaries', 'wardrobe']) {
    const scope = { kind, characterId: pack.manifest.characterId, version: pack.manifest.packageVersion };
    const { value } = (await call('sync.read', { scope })).view;
    expect(value.adultMode).toBeUndefined();
    const updated = await call('sync.apply', { scope, value: { ...value, adultMode: true } });
    expect(updated.view.adultMode).toBe(false);
    expect((await call('sync.read', { scope })).view.value).toEqual(value);
    await expect(call('sync.apply', { scope, value: {} })).rejects.toThrow();
  }
});

test('Android group rounds use all speakers and filtered references before runtime start', async () => {
  const call = boot();
  const participants = [{ characterId: 'demo.a', name: '甲' }, { characterId: 'demo.b', name: '乙' }];
  const record = { topic: '海边', participants, lines: [{ speaker: 'user', name: '你', text: '去哪里见面？' }] };
  const participantsContext = participants.map((person, index) => ({ ...person,
    profile: { summary: '介绍' + index, relationships: [{ characterId: participants[1 - index].characterId,
      label: '隐藏关系', spoiler: true }] }, persona: { roleInstruction: '口吻' + index },
    collection: { id: 'demo.group', name: '群岛', revision: '1', worldbook: { entries: [
      { id: 'pier', title: '地点', content: '琥珀码头' }, { id: 'end', title: '结局', content: '钥匙沉海', spoiler: true }] } },
  }));
  const { view } = await call('group.prompt', { record, participants, participantsContext, prompt: '用短句' });
  const [instruction, data] = view.messages;
  expect(instruction.content).toContain('"beats"');
  const round = JSON.parse(data.content);
  expect(round).toMatchObject({ topic: record.topic, participants, recent: record.lines, stylePreference: '用短句' });
  expect(round.speakers.map(({ speaker }: any) => [speaker.characterId, speaker.roleInstruction]))
    .toEqual([['demo.a', '口吻0'], ['demo.b', '口吻1']]);
  expect(data.content).toContain('琥珀码头');
  expect(data.content).not.toContain('隐藏关系');
  expect(data.content).not.toContain('钥匙沉海');
  const unsent = [{speaker:'demo.a',text:'尚未发出'}];
  const interrupted = await call('group.prompt',{record,participantsContext,unsent,replySpeed:'slow'});
  expect(interrupted.view.collectMs).toBe(420);
  expect(JSON.parse(interrupted.view.messages[1].content).unsent).toEqual(unsent);
  const summary = await call('group.prompt', { record, unsent });
  expect(JSON.stringify(summary.view)).not.toContain('尚未发出');
  expect(summary.view.messages[0].content).toContain('摘要');
});

test('group speaker uses personal context and shared lore, with idempotent confirmed memory', async () => {
  const call = boot();
  const characterId = pack.manifest.characterId;
  const record = { topic: '海边', participants: [{ characterId, name: '甲' }, { characterId: 'demo.peer', name: '乙' }], lines: [] };
  const speaker = { ...record.participants[0], profile: pack.profile, persona: pack.persona,
    collection: { id: 'demo.group', name: '群岛', revision: '1', worldbook: { entries: [{ id: 'pier', title: '家', content: '琥珀码头' }] },
      nodes: [{ id: 'self', characterId }, { id: 'peer', characterId: 'demo.peer' }],
      edges: [{ source: 'self', target: 'peer', label: '邻居' }, { source: 'peer', target: 'self', label: '隐藏关系', spoiler: true }] } };
  const result = await call('group.prompt', { speaker, record });
  expect(JSON.stringify(result.view)).toContain('琥珀码头');
  expect(JSON.stringify(result.view)).toContain('邻居');
  expect(JSON.stringify(result.view)).not.toContain('隐藏关系');
  await call('runtime.start', { pack, instanceId: 'memory', assetRevision: '1' });
  const input = { characterId, text: '一起散步', source: 'multi-chat:1' };
  await call('group.remember', input);
  const repeated = await call('group.remember', input);
  expect(repeated.save.companion.memories).toHaveLength(1);
  await expect(call('group.remember', { ...input, characterId: 'demo.peer' })).rejects.toThrow();
});

test('collection lore joins dialogue and respects spoilers and unloading', async () => {
  const call = boot();
  const group = { id: 'demo.group', revision: '1', name: '群岛', worldbook: { collectionId: 'demo.group', entries: [
    { id: 'place', title: '地点', content: '琥珀码头' }, { id: 'end', title: '结局', content: '钥匙沉海', spoiler: true }] } };
  await call('runtime.start', { pack: { ...pack, collection: group }, instanceId: 'group', assetRevision: '1', modelSettings: onlineModel });
  for (const mode of ['default', 'spoilers', 'unloaded']) {
    if (mode !== 'default') await call('collection.reload', { group: mode === 'spoilers' ? { ...group, spoilers: true } : null });
    await call('chat.send', { text: '你好' }, body => {
      expect(JSON.stringify(body).includes('琥珀码头')).toBe(mode !== 'unloaded');
      expect(JSON.stringify(body).includes('钥匙沉海')).toBe(mode === 'spoilers');
      return completion('晚上好。');
    });
  }
});
const completion = (content: string) => ({ choices: [{ message: { content }, finish_reason: 'stop' }] });

function plannedCompletion(continuation: string, lines: string[]) {
  const plan = { version: 1, continuation, beats: lines.map(text => ({ kind: 'message', text, pauseMs: 500 })) };
  const head = JSON.stringify({ mood: 'neutral', intent: 'respond', desktopAction: 'none', plan });
  return completion('<<<DESKET:HEAD>>>' + head + '<<<DESKET:BODY>>>' + lines.join('') + '<<<DESKET:END>>>');
}

test('message pacing is interruptible, and only the final line schedules a short follow-up', async () => {
  let now = Date.parse('2026-12-18T15:00:00+08:00');
  const call = boot(() => now);
  await call('runtime.start', { pack, instanceId: 'pace', assetRevision: '1', modelSettings: onlineModel });
  await call('proactive.save', { messagingEnabled: true, followupEnabled: true, careEnabled: false });
  const send = () => call('chat.send', { text: '今天去哪' }, () => plannedCompletion('continue', ['等等。','一起去吧。']));
  const first = await send();
  expect(first.view.messages.map(row => row.text)).toEqual(['今天去哪', '等等。']);
  expect(first.view.proactive.next).toBe(0);
  const second = await send();
  now += 500;
  const stale = await call('chat.advance', first.view.nextMessage);
  expect(stale.view.messages).toHaveLength(4);
  const final = await call('chat.advance', second.view.nextMessage);
  expect(final.view.messages.at(-1).text).toBe('一起去吧。');
  expect(final.view.proactive.next).toBe(now + 12000);
  now += 12000;
  const req = await call('proactive.prepare', { desktop: true });
  expect(req.view.state.proactive.lastResult).toBe('正在生成');
  expect(req.view.body.messages.at(-1).content).toContain('补充');
  const sent = await call('proactive.finish', { id: req.view.id, response: completion('带上伞吧。') });
  expect(sent.view.messages.at(-1).text).toBe('带上伞吧。');
  expect(sent.view.proactive.next).toBe(0);
});

test('a planned check-in survives restart, re-evaluates once and respects a new user turn', async () => {
  let now = Date.parse('2026-12-18T15:00:00+08:00');
  const options = { pack, instanceId: 'check-in', assetRevision: '1', modelSettings: onlineModel };
  const first = boot(() => now);
  await first('runtime.start', options);
  await first('proactive.save', { messagingEnabled: true, checkInEnabled: true, careEnabled: false });
  const pending = await first('chat.send', { text: '我有点累，休息下' }, () => plannedCompletion('check-in-1h', ['好好休息。']));
  expect(pending.view.proactive.next).toBe(now + 3600000);
  const call = boot(() => now);
  await call('runtime.start', { ...options, saved: pending.save });
  now += 3600000;
  const request = await call('proactive.prepare');
  expect(request.view.state.proactive.lastResult).toBe('正在生成');
  expect(request.view.body.messages.at(-1).content).toContain('60分钟');
  const skipped = await call('proactive.finish', { id: request.view.id, response: completion('[SKIP]') });
  expect(skipped.view.messages).toHaveLength(2);
  expect(skipped.view.proactive.next).toBe(0);
  await call('chat.send', { text: '再休息下' }, () => plannedCompletion('check-in-30m', ['好的。']));
  const back = await call('chat.send', { text: '休息好了' }, () => completion('那就好。'));
  expect(back.view.proactive.next).toBe(0);
});

test('proactive messages respect a pinned conversation while another conversation is open', async () => {
  let now = Date.parse('2026-12-18T16:00:00+08:00');
  const call = boot(() => now);
  await call('runtime.start', { pack, instanceId: 'pinned', assetRevision: '1', modelSettings: onlineModel });
  await call('proactive.save', { messagingEnabled: true, careEnabled: true, minHours: 0.5, maxHours: 0.5 });
  await call('session.active', { id: 'default', mode: 'manual' });
  const other = (await call('session.create', { title: '另一个会话' })).view.session.id;
  now += 1801000;
  const request = await call('proactive.prepare');
  expect(request.view.id).toBeTruthy();
  const sent = await call('proactive.finish', { id: request.view.id, response: completion('今天怎么样？') });
  expect(sent.view.session.id).toBe(other);
  expect(sent.view.messages).toHaveLength(0);
  expect(sent.events).toHaveLength(0);
  expect(sent.save.sessions.find(row => row.info.id === 'default').messages.at(-1).text).toBe('今天怎么样？');
  const local = await call('chat.send', { text: '聊点别的' }, () => completion('好呀'));
  expect(local.save.companion.proactive.unanswered).toBe(1);
  const deleted = await call('session.delete', { id: 'default' });
  expect(deleted.view.proactive.activeSession).toMatchObject({ id: other, mode: 'last-used' });
  const off = await call('proactive.save', { messagingEnabled: false, careEnabled: true });
  expect(off.view.proactive.config.enabled).toBe(false);
  now += 3600000;
  expect((await call('proactive.prepare')).view.body).toBeUndefined();
});

test('daily reality belongs to one session, character and request only', async () => {
  const now = Date.parse('2026-12-18T16:00:00+08:00');
  const call = boot(() => now);
  const start = await call('runtime.start', { pack, instanceId: 'daily', assetRevision: '1', modelSettings: onlineModel });
  const reality = { characterId: pack.manifest.characterId, sessionId: start.view.session.id,
    generatedAt: now, timezone: 'Asia/Shanghai', offsetMinutes: 480, city: '虚构港',
    calendar: { title: '临时排练', start: now + 60000, description: '私人内容' } };
  const sent = await call('chat.send', { text: '下午好', reality }, body => {
    const prompt = JSON.stringify(body.messages);
    expect(prompt).toContain('虚构港');
    expect(prompt).toContain('临时排练');
    expect(prompt).not.toContain('私人内容');
    return completion('下午好。');
  });
  expect(JSON.stringify(sent)).not.toMatch(/虚构港|临时排练/);
  for (const invalid of [undefined, { ...reality, characterId: 'other' }, { ...reality, sessionId: 'other' }]) {
    await call('chat.send', { text: '你好', reality: invalid }, body => {
      expect(JSON.stringify(body)).not.toContain('虚构港');
      return completion('你好。');
    });
  }
});

test('proactive care survives a worker restart, commits one local message and respects reply cooldown', async () => {
  let now = Date.parse('2026-12-18T16:00:00+08:00');
  const options = { pack, instanceId: 'care', assetRevision: '1', modelSettings: onlineModel };
  const first = boot(() => now);
  const start = await first('runtime.start', options);
  expect(start.view.proactive.config.enabled).toBe(false);
  const enabled = await first('proactive.save', { enabled: true, minHours: 0.5, maxHours: 0.5, maxUnanswered: 1 });
  expect(enabled.view.proactive.next).toBe(now + 1800000);
  expect((await first('proactive.prepare')).view.body).toBeUndefined();
  now += 1801000;
  const call = boot(() => now);
  await call('runtime.start', { ...options, instanceId: 'worker', saved: enabled.save });
  await call('runtime.activity', { active: false });
  const request = await call('proactive.prepare', { reality: { generatedAt: now, timezone: 'Asia/Shanghai',
    offsetMinutes: 480, city: '虚构港', care: true, characterId: pack.manifest.characterId,
    sessionId: enabled.view.proactive.dailySessionId } });
  expect(JSON.stringify(request.view.body)).toContain('虚构港');
  expect(JSON.stringify(request.save)).not.toContain('虚构港');
  expect(request.view.state.proactive).toMatchObject({ lastResult: '正在生成' });
  expect(request.view.body?.messages.at(-1).content).toContain('[SKIP]');
  expect(request.save.companion.proactive.attempts).toBe(1);
  expect((await call('proactive.prepare')).view.body).toBeUndefined();
  const finish = { id: request.view.id, background: true, response: completion('今天过得怎么样？') };
  const delivered = await call('proactive.finish', finish);
  expect(delivered.view.careMessage).toBe('今天过得怎么样？');
  expect(delivered.events).toHaveLength(0);
  expect(delivered.view.messages).toHaveLength(1);
  expect(delivered.save.companion.proactive.unanswered).toBe(1);
  expect((await call('proactive.finish', finish)).view.careMessage).toBeUndefined();
  now += 1801000;
  expect((await call('proactive.prepare')).view.state.proactive.reason).toContain('未回复');
  await call('runtime.activity', { active: true });
  const reply = await call('chat.send', { text: '挺好的' }, () => completion('那就好。'));
  expect(reply.view.session.title).toBe('挺好的');
  expect(reply.view.proactive.reason).toContain('冷却');
  expect(reply.save.companion.proactive.unanswered).toBe(0);
  const scope = { kind: 'messages', characterId: pack.manifest.characterId, version: pack.manifest.packageVersion, sessionId: 'default' };
  const synced = (await call('sync.read', { scope })).view.value;
  expect(synced.rows.map(row => row.role)).toEqual(['user', 'assistant']);
  now += 1800000;
  const rows = [{ id: 'remote-user', role: 'user', text: '刚到家', time: now - 1000 },
    { id: 'remote-reply', role: 'assistant', text: '欢迎回来', time: now }];
  const merged = await call('sync.apply', { scope, value: { expected: synced.revision, info: synced.info,
    ids: [...synced.rows, ...rows].map(row => row.id), rows } });
  expect(merged.view.messages.map(row => row.text)).toEqual(['今天过得怎么样？', '挺好的', '那就好。', '刚到家', '欢迎回来']);
  expect(merged.view.proactive.reason).toContain('冷却');
  expect((await call('sync.read', { scope })).view.value.rows).toHaveLength(4);
});

test('an online desktop defers Pocket care without consuming a generation attempt', async () => {
  let now = Date.parse('2026-12-18T16:00:00+08:00');
  const call = boot(() => now);
  await call('runtime.start', { pack, instanceId: 'paired', assetRevision: '1', modelSettings: onlineModel });
  await call('proactive.save', { enabled: true, minHours: 0.5, maxHours: 0.5 });
  expect((await call('proactive.due')).view.due).toBe(false);
  now += 1800000;
  expect((await call('proactive.due')).view.due).toBe(true);
  const deferred = await call('proactive.prepare', { desktop: true });
  expect(deferred.view.body).toBeUndefined();
  expect(deferred.save.companion.proactive).toMatchObject({ attempts: 0, next: now + 900000 });
  expect((await call('proactive.due')).view.due).toBe(false);
  now += 900000;
  const request = await call('proactive.prepare', { desktop: false });
  expect(request.save.companion.proactive.attempts).toBe(1);
  await call('proactive.finish', { id: request.view.id, cancel: true });
});

test('quiet hours, skip, cancellation and three daily opportunities are shared with PC', async () => {
  let now = Date.parse('2026-12-18T16:00:00+08:00');
  const call = boot(() => now);
  await call('runtime.start', { pack, instanceId: 'daily', assetRevision: '1', modelSettings: onlineModel });
  const config = { enabled: true, minHours: 0.5, maxHours: 0.5 };
  await call('proactive.save', { ...config, quietStart: 16, quietEnd: 17 });
  now += 1800000;
  expect((await call('proactive.prepare')).view.state.proactive.reason).toContain('免打扰');
  expect((await call('proactive.due')).view.due).toBe(false);
  now += 1800000;
  expect((await call('proactive.due')).view.due).toBe(true);
  const skip = await call('proactive.prepare');
  expect(skip.view.state.proactive).toMatchObject({ lastResult: '正在生成' });
  const result = await call('proactive.finish', { id: skip.view.id, response: completion('[SKIP]') });
  expect(result.save.companion.proactive.task.status).toBe('skipped');
  now += 1800000;
  const late = await call('proactive.prepare');
  await call('chat.send', { text: '在吗？' }, () => completion('在。'));
  expect((await call('proactive.finish', { id: late.view.id, response: completion('旧消息') })).view.messages).toHaveLength(2);
  now += 1800000;
  const last = await call('proactive.prepare');
  const sent = await call('proactive.finish', { id: last.view.id, response: completion('吃饭了吗？') });
  expect(sent.view.status).toBe('吃饭了吗？');
  expect(sent.events).toHaveLength(1);
  now += 1800000;
  expect((await call('proactive.prepare')).view.state.proactive.reason).toContain('今日');
});

test('assistance uses current character context and leaves drafts and suggestions out of history', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'assist', assetRevision: '1', modelSettings: onlineModel });
  const settings = { suggest: { enabled: true, model: 'ideas' }, complete: { enabled: true } };
  const start = { kind: 'suggest', sessionId: 'default', settings };
  await expect(call('assist.prepare', { ...start, kind: 'title' })).rejects.toThrow('请等待一轮对话结束');
  const first = (await call('assist.prepare', start)).view;
  expect(first.body.model).toBe('ideas');
  expect(JSON.parse(first.body.messages[1].content).character.name).toBe(pack.manifest.name);
  const prompts = { global: { suggest: '短句', title: '标题专用' }, character: { suggest: '礼貌用语' } };
  const custom = (await call('assist.prepare', { ...start, prompts })).view;
  expect(custom.body.messages[1].content).toContain('全局补充：短句\n角色补充：礼貌用语');
  expect(custom.body.messages[1].content).not.toContain('标题专用');
  const options = await call('assist.finish', { ...start, revision: first.revision, response: completion('{"suggestions":["你好"]}') });
  expect(options.view.suggestions).toEqual(['你好']);
  expect(options.save).toBeUndefined();
  const typed = { ...start, kind: 'complete', prefix: '你好' };
  const next = (await call('assist.prepare', typed)).view;
  expect(next.body.model).toBe(onlineModel.model);
  expect((await call('assist.finish', { ...typed, revision: next.revision, response: completion('{"suffix":"你好呀"}') })).view.suffix).toBe('呀');
  await call('chat.send', { text: '你好呀' }, () => completion('晚上好。'));
  await expect(call('assist.finish', { ...typed, revision: next.revision, response: completion('{"suffix":"呀"}') })).rejects.toThrow();
  const title = { kind: 'title', sessionId: 'default' };
  const request = (await call('assist.prepare', title)).view;
  expect(JSON.parse(request.body.messages[1].content).messages).toHaveLength(2);
  const result = { ...title, revision: request.revision, response: completion('{"title":"夜晚的招呼"}') };
  const updated = await call('assist.finish', result);
  expect(updated.save.sessions[0].info.title).toBe('夜晚的招呼');
  await call('session.update', { id: 'default', patch: { title: '我的标题' } });
  await expect(call('assist.finish', result)).rejects.toThrow();
  expect((await call('runtime.save')).view.session.title).toBe('我的标题');
});
const packet = (appearance: object, intent = 'accept') => `<<<DESKET:HEAD>>>${JSON.stringify({ intent, mood: 'amused', appearance })}<<<DESKET:BODY>>>好。[m:neutral]换好了。<<<DESKET:END>>>`;

test('a missing end marker is recoverable once for normal dialogue with explicit stop only', async () => {
  const content = '<<<DESKET:HEAD>>>\n{"mood":"neutral","intent":"respond","desktopAction":"none"}\n<<<DESKET:BODY>>>\n[m:neutral]我在。';
  for (const streaming of [true, false]) {
    const call = boot();
    await call('runtime.start', { pack, instanceId: 'missing-end', assetRevision: '1', modelSettings: { ...onlineModel, streaming } });
    let attempts = 0;
    const result = await call('chat.send', { text: '在吗' }, (_, push) => {
      attempts++;
      if (streaming) expect(push(content)).toBe('我在。');
      return completion(content);
    });
    expect(attempts).toBe(1);
    expect(result.view.notice).toBeUndefined();
    expect(result.view.messages.at(-1).text).toBe('我在。');
    for (const finish_reason of [null, 'length', 'content_filter']) {
      const failed = await call('chat.send', { text: '再说一次' }, () => ({ choices: [{ message: { content }, finish_reason }] }));
      expect(failed.view.notice).toBeTruthy();
      expect(failed.view.messages).toHaveLength(2);
    }
  }
});

test('native protocols send one structured turn and commit only completed changes', async () => {
  for (const protocol of ['responses', 'messages', 'interactions']) {
    const call = boot();
    await call('runtime.start', { pack: clothingPack(), instanceId: protocol, assetRevision: '1', modelSettings: { ...onlineModel, protocol } });
    const content = JSON.stringify({intent:'accept', happiness:1, desktopAction:'none',
      appearance:[{outfit:'suit',pose:'sitting',substate:''}], segments:[{mood:'neutral', action:0, text:'换好了。'}]});
    let requests = 0;
    const send = (finish_reason: string | null) => call('chat.send', { text: '换上西装，然后坐下吧' }, (body,push) => {
      requests++;
      expect(body.tools).toBeUndefined();
      expect(body.response_format.type).toBe('json_schema');
      expect(JSON.stringify(body.messages)).not.toContain('<<<DESKET:');
      const cut = content.indexOf('换好了。') + 1;
      expect(push(content.slice(0,cut))).toBe('换');
      expect(push(content.slice(cut))).toBe('换好了。');
      return {choices:[{finish_reason,message:{content}}]};
    });
    expect((await send(null)).view.notice).toBeTruthy();
    expect((await call('runtime.save')).save.state.settings.outfit).not.toBe('suit');
    const result = await send('stop');
    expect(result.view.notice).toBeUndefined();
    expect(result.view.messages.at(-1).text).toBe('换好了。');
    expect(result.save.state.settings).toMatchObject({outfit:'suit',pose:'sitting'});
    expect(requests).toBe(2);
  }
});

test('inline turns stream only dialogue and commit poses, clothing and expressions together', async () => {
  const call = boot();
  await call('runtime.start', { pack: clothingPack(), instanceId: 'inline', assetRevision: '1', modelSettings: onlineModel });
  const content = packet({ outfit: 'suit', pose: 'sitting' });
  const result = await call('chat.send', { text: '换上西装，然后坐下吧' }, (body, push) => {
    expect(body.stream).toBe(true);
    expect(body.messages.at(-1).content).toContain('<<<DESKET:HEAD>>>');
    expect(body.messages.at(-1).content).toContain('<<<DESKET:END>>>');
    expect(body.messages.at(-2).content).toContain('西装');
    expect(body.messages.at(-2).content).not.toContain('限定装');
    const chunks = content.split('好。');
    expect(push(chunks[0])).toBe('');
    expect(push('好。[m:neu')).toBe('好。');
    expect(push('tral]换好了。<<<DESKET:END>>>')).toBe('好。换好了。');
    return completion(content);
  });
  expect(result.view.notice).toBeUndefined();
  expect(result.save.state.settings).toMatchObject({ outfit: 'suit', pose: 'sitting', adultMode: false });
  expect(result.view.messages.at(-1).text).toBe('好。换好了。');
  expect(result.events[0].payload.nativeAnimation.expression).toMatchObject({ enter: 'amused', settle: 'neutral' });
  const failed = await call('chat.send', { text: '换回默认外观' }, (_, push) => {
    const broken = packet({ outfit: 'base' }).split('<<<DESKET:END>>>')[0];
    push(broken);
    return completion(broken);
  });
  expect(failed.view.notice).toContain('中断');
  const fenced = await call('chat.send', { text: '换回默认外观' }, () => completion(`\`\`\`\n${packet({ outfit: 'base' })}\n\`\`\``));
  expect(fenced.view.notice).toContain('代码块');
  const trailing = await call('chat.send', { text: '换回默认外观' }, () => completion(`${packet({ outfit: 'base' })}。`));
  expect(trailing.view.notice).toContain('多余内容');
  expect(failed.view.messages).toHaveLength(2);
  expect((await call('runtime.save')).save.state.settings.outfit).toBe('suit');
});

test('changing privacy from an inspected profile persists without a presentation stream', async () => {
  const inspect = boot();
  const options = { pack: clothingPack(), instanceId: 'inspect', assetRevision: '1', textOnly: true };
  const characterId = options.pack.manifest.characterId;
  const opened = await inspect('runtime.start', options);
  expect(opened.view).toMatchObject({ hasAdultContent: true, adultMode: false });
  const enabled = await inspect('character.privacy', { characterId, enabled: true });
  expect(enabled.events).toHaveLength(0);
  const companion = boot();
  const restored = await companion('runtime.start', { ...options, instanceId: 'live', textOnly: false, saved: enabled.save });
  expect(restored.view.adultMode).toBe(true);
  const disabled = await companion('character.privacy', { characterId, enabled: false });
  expect(disabled.view.adultMode).toBe(false);
});

test('restricted artwork needs local consent, survives reload and clears on revocation', async () => {
  const call = boot();
  const params = { pack: clothingPack(), instanceId: 'privacy', assetRevision: '1', modelSettings: { ...onlineModel, streaming: false } };
  await call('runtime.start', params);
  const send = (intent = 'accept') => call('chat.send', { text: '换上限定装' }, body => {
    expect(body.stream).toBeUndefined();
    return completion(packet({ outfit: 'private', adultMode: true }, intent));
  });
  expect((await send()).save.state.settings).toMatchObject({ adultMode: false, outfit: 'base' });
  const characterId = params.pack.manifest.characterId;
  await expect(call('character.privacy', { characterId: 'other', enabled: true })).rejects.toThrow('当前角色已切换');
  await call('character.privacy', { characterId, enabled: true });
  expect((await send('decline')).save.state.settings.outfit).toBe('base');
  const allowed = await send();
  expect(allowed.save.state.settings.outfit).toBe('private');
  const reopened = boot();
  const restored = await reopened('runtime.start', { ...params, saved: allowed.save });
  expect(restored.view.adultMode).toBe(true);
  expect(restored.events[0].payload.assets).toContain('private');
  await reopened('wardrobe.open');
  const disabled = await reopened('character.privacy', { characterId, enabled: false });
  expect(disabled.view.wardrobe).toBeNull();
  expect(disabled.save.state.settings).toMatchObject({ adultMode: false, outfit: 'base' });
  expect(disabled.events[0].payload.assets).not.toContain('private');
});

test('unrelated, negated, mismatched and unsupported targets preserve the current outfit', async () => {
  const call = boot();
  await call('runtime.start', { pack: clothingPack(), instanceId: 'guard', assetRevision: '1', modelSettings: onlineModel });
  for (const [text, appearance] of [
    ['下午好', { outfit: 'suit' }],
    ['别换上西装', { outfit: 'suit' }],
    ['请换上西装', { outfit: 'suit', pose: 'missing' }],
    ['请换上西装', { pose: 'sitting' }],
    ['请换上西装', { outfit: 'suit', meaning: { actor: 'user', mode: 'request' } }],
  ] as const) {
    const result = await call('chat.send', { text }, () => completion(packet(appearance)));
    expect(result.save.state.settings).toMatchObject({ outfit: 'base', pose: 'standing', adultMode: false });
  }
});

test('legacy segment streams hide JSON, plain text remains compatible and failures are retryable', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'legacy', assetRevision: '1', modelSettings: onlineModel });
  const content = JSON.stringify({ segments: [{ emotion: 'amused', text: '早上好。' }] });
  const first = await call('chat.send', { text: '早' }, (_, push) => {
    expect(push(content)).toBe('早上好。');
    return completion(content);
  });
  expect(first.view.messages.at(-1).text).toBe('早上好。');
  const failed = await call('chat.send', { text: '晚安' }, (_, push) => {
    expect(push('<think>草稿')).toBe('');
    return completion('<think>草稿');
  });
  expect(failed.view.notice).toBeTruthy();
  expect(failed.save).toBeUndefined();
  const retry = await call('chat.send', { text: '晚安' }, (_, push) => {
    expect(push('晚安。')).toBe('晚安。');
    return completion('晚安。');
  });
  expect(retry.view.messages).toHaveLength(4);
  expect(retry.view.messages.at(-1).text).toBe('晚安。');
});

test('embedded core matches the pinned bundle digest', () => {
  const sha = (file: string) => createHash('sha256').update(bytes(file)).digest('hex');
  expect(sha('desket-core.js')).toBe(vendor.coreSha256);
  const nativeSources = join(root, '../java/app/desket/pocket');
  const pin = readFileSync(join(nativeSources, 'EmbeddedCoreDigest.kt'), 'utf8');
  expect(pin).toContain(`EMBEDDED_CORE_SHA256 = "${vendor.coreSha256}"`);
  expect(sha('authority.json')).toBe(vendor.authoritySha256);
  const bridge = readFileSync(join(nativeSources, 'CoreBridge.kt'), 'utf8');
  expect(bridge).toContain(`EMBEDDED_AUTHORITY_SHA256 = "${vendor.authoritySha256}"`);
  const snapshot = Bun.spawnSync(['git', 'show', `${vendor.desktopCommit}:src/shared/core/snapshot.json`], { cwd: desktop });
  expect(snapshot.exitCode).toBe(0);
  const committed = JSON.parse(snapshot.stdout.toString('utf8'));
  expect(committed.version).toBe(vendor.coreVersion);
  if (!vendor.worktreeSnapshot) expect(committed.commit).toBe(vendor.coreCommit);
  if (vendor.worktreeSnapshot) {
    const current = JSON.parse(readFileSync(join(desktop, 'src/shared/core/snapshot.json'), 'utf8'));
    expect(createHash('sha256').update(JSON.stringify(current)).digest('hex')).toBe(vendor.worktreeSnapshot);
    for (const [file, expected] of Object.entries(current.sha256)) {
      const source = readFileSync(join(desktop, 'src/shared/core', file), 'utf8').replaceAll('\r\n', '\n');
      expect(createHash('sha256').update(source).digest('hex')).toBe(expected);
    }
  }
});

test('overlay pose is temporary, survives refresh and respects available artwork', async () => {
  const variant = structuredClone(pack);
  variant.appearanceRules.poseNames.sitting = '坐下';
  variant.appearance.composition.poses.sitting = structuredClone(variant.appearance.composition.poses.standing);
  const call = boot();
  await call('runtime.start', { pack: variant, instanceId: 'edge', assetRevision: 'edge-pack' });
  const seated = await call('overlay.edge', { pose: 'sitting' });
  expect(seated.view.edgePose).toBe('sitting');
  expect(seated.events[0].payload.pose).toBe('sitting');
  const refreshed = await call('role.refresh');
  expect(refreshed.view.edgePose).toBe('sitting');
  expect(refreshed.save.state.settings.pose).toBe('standing');
  expect((await call('overlay.edge', { pose: null })).events[0].payload.pose).toBe('standing');
  const original = boot();
  await original('runtime.start', { pack, instanceId: 'edge-static', assetRevision: 'edge-pack' });
  expect((await original('overlay.edge', { pose: 'sitting' })).events).toBeEmpty();
});

test('action input, paged history and explicit memory extraction use the current session', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'chat', assetRevision: 'chat-pack' });
  const first = await call('chat.send', { text: '你好', action: '递上一杯茶' });
  const [user, assistant] = first.view.messages;
  expect(user).toMatchObject({ text: '【实际行动】\n递上一杯茶\n\n【对话】\n你好', role: 'user' });
  for (let index = 0; index < 12; index++) await call('chat.send', { text: String(index) });
  expect((await call('session.history', { offset: 24 })).view.historyPage).toHaveLength(2);
  expect((await call('role.refresh')).view.historyOffset).toBe(24);
  const sessionId = first.view.session.id;
  await call('model.settings', { enabled: false, memoryModel: 'summary' });
  await expect(call('memory.remember', { sessionId, sourceId: user.id })).rejects.toThrow('在线聊天');
  await call('model.settings', { enabled: true, baseUrl: 'https://example.test', model: 'chat', memoryModel: 'summary' });
  await call('memory.settings', {allowOnline: true});
  await expect(call('memory.remember', { sessionId, sourceId: assistant.id })).rejects.toThrow('自己的消息');
  const remembered = await call('memory.remember', { sessionId, sourceId: user.id }, body => {
    expect(body.model).toBe('summary');
    const content = JSON.stringify({ memories: [{ sourceId: user.id, quote: '递上一杯茶', text: '用户递了一杯茶', importance: 3 }] });
    return { choices: [{ message: { content }, finish_reason: 'stop' }] };
  });
  expect(remembered.view.memories[0]).toMatchObject({ text: '用户递了一杯茶', pinned: true });
  await call('model.settings', { enabled: false });
  expect((await call('chat.send', { text: '谢谢' })).view.historyOffset).toBe(0);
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
  await call('model.settings', { enabled: true, baseUrl: 'https://example.test', model: 'desket-example', memoryModel: 'summarizer' });
  await call('memory.settings', {allowOnline: true});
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

test('message sync merges offline turns without re-playing them or switching sessions', async () => {
  const call = boot();
  const params = { pack, instanceId: 'offline', assetRevision: 'peer' };
  await call('runtime.start', params);
  const local = await call('chat.send', { text: '手机消息' });
  const scope = { kind: 'messages', characterId: pack.manifest.characterId, version: pack.manifest.packageVersion, sessionId: 'default' };
  const snapshot = (await call('sync.read', { scope })).view.value;
  expect(Object.keys(snapshot.rows[0]).sort()).toEqual(['id', 'role', 'sequence', 'text', 'time', 'turnId']);
  const rows = [{ id: 'first', role: 'user', text: '电脑消息', time: 1 }, { id: 'second', role: 'assistant', text: '收到', time: 2 }];
  const value = { expected: snapshot.revision, info: snapshot.info, ids: ['first', 'second', ...snapshot.rows.map(row => row.id)], rows };
  const merged = await call('sync.apply', { scope, value });
  expect(merged.events).toBeEmpty();
  expect(merged.view.messages.slice(2)).toEqual(local.view.messages);
  expect(merged.view.session.messageCount).toBe(4);
  expect(merged.save.state.history.map(row => row.content)).toEqual(merged.view.messages.map(row => row.text));
  await expect(call('sync.apply', { scope, value })).rejects.toThrow('刚刚更新');
  const other = { ...scope, sessionId: 'other' };
  const imported = await call('sync.apply', { scope: other, value: { expected: '', info: { ...snapshot.info, id: 'other', title: '独立会话', timelineId: 'later', timelineOrder: 4 }, ids: ['first', 'second'], rows } });
  expect(imported.view.session.id).toBe('default');
  const reopened = boot();
  await reopened('runtime.start', { ...params, saved: imported.save });
  const selected = await reopened('session.select', { id: 'other' });
  expect(selected.view.session).toMatchObject({title:'独立会话', timelineId:'later', timelineOrder:4});
  expect(selected.view.messages.map(row => row.text)).toEqual(['电脑消息', '收到']);
  await expect(reopened('sync.read', { scope: { ...scope, characterId: 'wrong.role' } })).rejects.toThrow();
});

test('a peer appends a later message and a standalone follow-up exactly once', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'multi', assetRevision: 'peer' });
  const scope = { kind: 'messages', characterId: pack.manifest.characterId, version: pack.manifest.packageVersion };
  const post = async body => (await call('sync.peer', { route: 'messages', owner: 'one', body: { scope, ...body } })).view.peerResponse;
  const { id, revision } = (await post({ op: 'index' })).sessions[0];
  const rows = ['user', 'assistant', 'assistant'].map((role, sequence) => ({
    id: 'row' + sequence, turnId: 'turn', sequence, role, text: '对话' + sequence, time: 1000 + sequence,
  }));
  const start = await post({ op: 'append', id, revision, rows: rows.slice(0, 2) });
  await expect(post({ op: 'append', id, revision: start.revision, rows: [{ ...rows[2], sequence: 3 }] })).rejects.toThrow();
  const tail = [rows[2], { ...rows[1], id: 'late', turnId: 'new', origin: 'follow-up', time: 2000 }];
  const end = await post({ op: 'append', id, revision: start.revision, rows: tail });
  expect(end.added).toBe(2);
  expect((await post({ op: 'append', id, revision: end.revision, rows: tail })).added).toBe(0);
  expect((await post({ op: 'read', multiReply: true, known: [], id, revision: end.revision })).rows).toEqual([...rows, tail[1]]);
  const legacy = await post({ op: 'read', known: [], id, revision: end.revision });
  expect(legacy.rows.map(row => row.text)).toEqual(['对话0', '对话1对话2']);
});

test('foreground peers serialize chat turns, merge complete pairs and reject stale snapshots', async () => {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'peer', assetRevision: 'peer' });
  const { characterId, packageVersion: version } = pack.manifest;
  const scope = { kind: 'messages', characterId, version };
  const post = async (route, body, owner = 'one') => (await call('sync.peer', { route, owner, body: { scope, ...body } })).view.peerResponse;
  const { id, revision } = (await post('messages', { op: 'index' })).sessions[0];
  const turn = { op: 'reserve', id, revision, turnId: 'first-round-0001' };
  await post('messages', turn);
  await expect(post('messages', turn, 'two')).rejects.toThrow();
  await expect(call('chat.send', { text: 'test' })).rejects.toThrow();
  const rows = ['user', 'assistant'].map((role, i) => ({ id: 'turn' + i, role, text: role, time: Date.now() }));
  const result = await post('messages', { ...turn, op: 'append', rows });
  expect(result.added).toBe(2);
  expect((await post('messages', { id, revision: result.revision, op: 'read', known: [] })).rows).toEqual(rows);
  const care = { ...scope, kind: 'care' };
  const before = await post('read', { scope: care });
  const action = { scope: care, actionId: 'rest-action-0001', action: 'rest', revision: before.revision };
  const settled = await post('care', action);
  expect(settled.value.actionId).toBe(action.actionId);
  expect(await post('care', action)).toEqual(settled);
  expect(await post('care', { ...action, actionId: 'rest-action-0002' })).toEqual(settled);
  const preferences = { ...scope, kind: 'preferences' };
  const saved = await post('read', { scope: preferences });
  const apply = { scope: preferences, revision: saved.revision, value: { ...saved.value, address: '同步' } };
  await post('apply', apply);
  await expect(post('apply', apply)).rejects.toThrow();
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

test('standby settles elapsed care and wakes at the end of a manual sleep override', async () => {
  let now = new Date(2026, 11, 17, 13).getTime();
  const call = boot(() => now);
  await call('runtime.start', { pack, instanceId: 'idle', assetRevision: 'test' });
  const rest = await call('role.action', { action: 'rest' });
  expect(rest.view.sleepBoundary).toBe(now + 7200000);
  now += 900000;
  const idle = await call('role.refresh');
  expect(idle.save.state.lastUpdated).toBe(now);
  expect(idle.view.sleepBoundary).toBe(rest.view.sleepBoundary);
  now = rest.view.sleepBoundary;
  const awake = await call('role.refresh');
  expect(awake.save.state.sleepOverride).toBeNull();
  expect(awake.view.sleepBoundary).not.toBe(now);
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

test('wardrobe merges package states and frames both expression previews', async () => {
  const variant = structuredClone(pack);
  const { assets, poses } = variant.appearance.composition;
  Object.assign(poses.standing, { width: 400, height: 800, runtimeEyes: { neutral: 'eyes' } });
  assets.eyes = { ...assets.body, x: 100, y: 70, width: 80, height: 20, order: 20 };
  poses.sitting = { ...poses.standing, contentTop: .3, runtimeEyes: { neutral: 'seatedEyes' } };
  assets.seatedEyes = { ...assets.eyes, y: 310 };
  variant.appearanceRules.poseNames.sitting = '坐姿';
  const scope = 'standing:base';
  variant.wardrobe = { substates: { [scope]: [{ id: 'art', name: '原图 · 普通' }, { id: 'wet', name: '重复状态' }] } };
  variant.clothing = { substates: { [scope]: [{ id: 'wet', name: '湿身', bodyKind: 'wet' }] } };
  const call = boot();
  await call('runtime.start', { pack: variant, instanceId: 'wardrobe-test', assetRevision: 'package' });
  const { cards } = (await call('wardrobe.open')).view.wardrobe;
  expect(cards).toContainEqual(expect.objectContaining({ id: 'substate:art', section: '着装状态' }));
  expect(cards).toContainEqual(expect.objectContaining({ id: 'substate:wet', section: '特殊状态组合' }));
  expect(cards.filter((item: { id: string }) => item.id === 'substate:wet')).toHaveLength(1);
  const { preview, comparison } = (await call('wardrobe.tab', { tab: 'expression' })).view.wardrobe;
  expect(preview.height).toBeLessThan(30);
  expect(preview.width).toBe(preview.height);
  expect(comparison).toEqual(preview);
  const seated = (await call('wardrobe.pose', { pose: 'sitting' })).view.wardrobe.preview;
  expect(seated.pose).toBe('sitting');
  expect(seated.height).toBe(preview.height);
  const eyePosition = (frame: { pool: { assetId: string; y: number }[] }, id: string) => frame.pool.find(layer => layer.assetId === id)?.y;
  expect(eyePosition(seated, 'seatedEyes')).toBe(eyePosition(preview, 'eyes'));
  assets.seatedEyes.height = 800;
  const fallback = boot();
  await fallback('runtime.start', { pack: variant, instanceId: 'fallback', assetRevision: 'package' });
  await fallback('wardrobe.open');
  await fallback('wardrobe.tab', { tab: 'expression' });
  const cropped = (await fallback('wardrobe.pose', { pose: 'sitting' })).view.wardrobe.preview;
  expect(cropped.height).toBe(35);
  expect(eyePosition(cropped, 'seatedEyes')).toBeCloseTo(8.75);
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

const journalModel = { enabled: true, baseUrl: 'https://example.test', model: 'dialogue', memoryModel: 'journal' };
async function journalHost() {
  const call = boot();
  await call('runtime.start', { pack, instanceId: 'journal', assetRevision: '1', modelSettings: journalModel });
  return call;
}

test('online processing is opt-in, bound to the service, and stays off for local replies', async () => {
  const call = await journalHost();
  const first = await call('chat.send', {text: 'hello'}, () => completion('hi'));
  expect(first.view.memorySettings.pending).toBe(0);
  await call('memory.settings', {allowOnline: true});
  for (let i=0; i<6; i++) {
    const turn = await call('chat.send', {text: 'message ' + i}, () => completion('hi'));
    expect(turn.view.memorySettings.due).toBe(i===5);
  }
  const changed = await call('model.settings', {...journalModel, baseUrl: 'https://other.example'});
  expect(changed.view.memorySettings).toMatchObject({pending:0,due:false,allowOnline:false});
  await call('memory.settings', {allowOnline:true});
  await call('model.settings', {...journalModel,enabled:false});
  for (let i=0; i<6; i++) {
    const turn = await call('chat.send', {text: 'local ' + i});
    expect(turn.view.memorySettings).toMatchObject({pending:0,due:false});
  }
  await expect(call('memory.extract')).rejects.toThrow('在线聊天');
});

test('journal scopes gate future facts, pinned records, and both capture paths', async () => {
  const call = await journalHost();
  await call('memory.settings', {allowOnline:true});
  const early = (await call('session.create', {title:'前章',timelineOrder:1})).view.session;
  await call('session.create', {title:'后章',timelineOrder:2});
  const later = await call('chat.send', {text:'记住：我喜欢拿铁'});
  const id = later.view.memorySettings.change.id;
  await call('memory.update',{id,pinned:true});
  await call('session.select',{id:early.id});
  for (const memoryPolicy of ['timeline','global','isolated']) {
    await call('session.update',{id:early.id,patch:{memoryPolicy}});
    const turn = await call('chat.send',{text:'来杯咖啡'}, body => {
      expect(JSON.stringify(body.messages).includes('我喜欢拿铁')).toBe(memoryPolicy==='global');
      return completion('好的');
    });
    if (memoryPolicy==='isolated') {
      expect(turn.view.memorySettings.pending).toBe(0);
      await expect(call('memory.remember',{sessionId:early.id,sourceId:turn.view.messages.at(-2).id})).rejects.toThrow('独立');
    }
  }
});

test('deleting a session purges only its queue and optional memories, old sync cannot resurrect them', async () => {
  const call = await journalHost();
  const scope = {kind:'memories',characterId:pack.manifest.characterId,version:pack.manifest.packageVersion};
  await call('memory.settings',{allowOnline:true});
  const first = await call('chat.send',{text:'记住：我喜欢美式'});
  await call('chat.send',{text:'discard me'},()=>completion('ok'));
  const stale = (await call('sync.read',{scope})).view.value;
  await call('session.create',{title:'保留'});
  await call('chat.send',{text:'keep me'},()=>completion('ok'));
  const removed = await call('session.delete',{id:first.view.session.id,forget:true});
  expect(removed.view.memorySettings.pending).toBe(1);
  expect((await call('sync.apply',{scope,value:stale})).view.memories).toHaveLength(0);
  await call('memory.extract',{},body=>{
    expect(JSON.parse(body.messages[1].content).messages.map((m:any)=>m.text)).toEqual(['keep me']);
    return completion(JSON.stringify({memories:[]}));
  });
  expect((await call('memory.add',{text:'我喜欢美式'})).view.memories).toHaveLength(1);
});

test('journal search and pagination span all records independently of the six-item chat limit', async () => {
  const call = await journalHost();
  for (let i=0;i<105;i++) await call('memory.add',{text:'偏好 '+i});
  const last = await call('memory.list',{query:'偏好',page:2});
  expect(last.view.memorySettings).toMatchObject({total:105,pages:3,page:2});
  expect(last.view.memories).toHaveLength(5);
  expect(last.view.memories.at(-1).text).toBe('偏好 0');
});

test('sensitive candidates stay out of chats until confirmed and undo is scoped to the last change', async () => {
  const call = await journalHost();
  await call('memory.settings',{allowOnline:true});
  const line = await call('chat.send',{text:'我对花生过敏'},()=>completion('好'));
  const sourceId = line.view.messages[0].id;
  const summary = await call('memory.extract',{},()=>completion(JSON.stringify({memories:[{text:'用户花生过敏',quote:'花生过敏',sourceId}]})));
  const id = summary.view.memorySettings.change.id;
  expect(summary.view.memories[0].group).toBe('review');
  const scope = {kind:'memories',characterId:pack.manifest.characterId,version:pack.manifest.packageVersion};
  const snapshot = (await call('sync.read',{scope})).view.value;
  expect(snapshot.rows).toBeEmpty();
  expect((await call('sync.apply',{scope,value:snapshot})).view.memories[0].group).toBe('review');
  const ask = (visible:boolean) => call('chat.send',{text:'花生'},body=>{
    expect(JSON.stringify(body.messages).includes('用户花生过敏')).toBe(visible);
    return completion('好');
  });
  await ask(false);
  await call('memory.update',{id,text:'用户花生过敏'});
  await ask(true);
  const saved = await call('chat.send',{text:'记住：我们一起看过雪'});
  await expect(call('memory.undo',{id})).rejects.toThrow('更新');
  const undone = await call('memory.undo',{id:saved.view.memorySettings.change.id});
  expect(undone.view.memories.map((m:any)=>m.id)).toEqual([id]);
});

test('story timeline isolates node context, skips daily memory, and restores daily history', async () => {
  const characterId = pack.manifest.characterId;
  const timeline = {
    format: 'desket-story-timeline', version: 1, collectionId: 'demo.story', timelineId: 'main',
    defaultNodeId: 'before', playerId: 'player',
    entities: [{ id: 'player', name: '你' }, { id: 'hero', name: '测试角色' }],
    routes: [{ id: 'common', name: '共通线' }, { id: 'bond', name: '羁绊线' }],
    nodes: [
      { id: 'before', name: '初遇', parentId: null, routeId: 'common', order: 1, eventIds: ['meet'] },
      { id: 'promise', name: '约定', parentId: 'before', routeId: 'bond', order: 2, eventIds: ['pact'] },
    ],
    events: [
      { id: 'meet', text: '在车站初遇', sourceIds: ['s1'], knowledge: [{ entityId: 'hero', knownFrom: 'before' }] },
      { id: 'pact', text: '定下风铃约定', sourceIds: ['s2'], knowledge: [{ entityId: 'hero', knownFrom: 'promise' }] },
    ],
    entries: [
      { id: 'e1', text: '蓝色的旧书店', visibility: { fromNode: 'promise', knownBy: ['hero'] }, sourceIds: ['s2'] },
    ],
    sources: [{ id: 's1', locator: 'ch1' }, { id: 's2', locator: 'ch2' }],
  };
  const storyStates = {
    format: 'desket-story-states', version: 1, collectionId: 'demo.story', timelineId: 'main',
    characterId, entityId: 'hero', playerId: 'player', base: '测试基础人设', sourceIds: ['s1'],
    routeIds: ['bond'],
    states: [
      { nodeId: 'before', changes: { relationship: '初识' }, sourceIds: ['s1'] },
      { nodeId: 'promise', changes: { relationship: '亲近伙伴' }, sourceIds: ['s2'] },
    ],
  };
  const group = {
    id: 'demo.story', revision: '1', name: '测试作品',
    members: [{ characterId, entityId: 'hero' }],
    timeline,
  };
  const call = boot();
  const started = await call('runtime.start', {
    pack: { ...pack, storyStates, collection: group },
    instanceId: 'story-test', assetRevision: '1', modelSettings: { ...onlineModel, memoryModel: 'offline-test' },
  });
  expect(started.view.storyChoices).toHaveLength(2);
  expect(started.view.storyError).toBe('');

  const beforeKey = started.view.storyChoices.find((c: any) => c.id === 'before').key;
  const promiseKey = started.view.storyChoices.find((c: any) => c.id === 'promise').key;

  await call('memory.add', { text: '日常记忆秘密词' });
  await call('chat.send', { text: '日常暗号是海鸥' }, () => completion('记住了海鸥。'));

  await expect(call('session.story', { id: started.view.session.id, key: 'invalid-key' })).rejects.toThrow('剧情节点无效');
  const switched = await call('session.story', { id: started.view.session.id, key: promiseKey });
  expect(switched.view.session.storyKey).toBe(promiseKey);

  const prompts: string[] = [];
  expect(switched.view.proactive.dailySessionId).toBeUndefined();
  const storyReply = await call('chat.send', { text: '约定暗号是风铃', reality: { characterId,
    sessionId: started.view.session.id, generatedAt: new Date(2026, 11, 17, 13).getTime(),
    timezone: 'Asia/Shanghai', offsetMinutes: 480, city: '虚构港' } }, body => {
    expect(JSON.stringify(body)).not.toContain('虚构港');
    prompts.push(JSON.stringify(body.messages));
    return completion('嗯，风铃。');
  });
  expect(prompts[0]).toContain('蓝色的旧书店');
  expect(prompts[0]).not.toContain('日常记忆秘密词');
  expect(prompts[0]).not.toContain('海鸥');
  const storyUserMsg = storyReply.view.messages.find((m: any) => m.text === '约定暗号是风铃');
  expect(storyUserMsg.storyKey).toBe(promiseKey);
  await expect(call('memory.remember', { sessionId: started.view.session.id, sourceId: storyUserMsg.id })).rejects.toThrow('故事进度');

  await call('session.story', { id: started.view.session.id, key: beforeKey });
  await call('chat.send', { text: '你好' }, body => {
    prompts.push(JSON.stringify(body.messages));
    return completion('你好。');
  });
  expect(prompts[1]).not.toContain('风铃');
  expect(prompts[1]).not.toContain('蓝色的旧书店');

  await call('session.story', { id: started.view.session.id, key: null });
  const dailyAgain = await call('chat.send', { text: '还记得刚才的暗号吗' }, body => {
    prompts.push(JSON.stringify(body.messages));
    return completion('海鸥。');
  });
  expect(dailyAgain.view.session.storyKey).toBeUndefined();
  expect(prompts[2]).toContain('海鸥');
  expect(prompts[2]).not.toContain('风铃');
});

test('deep history search returns through a second bridge request and commits a single turn',async()=>{
  const chat=boot();
  await chat('runtime.start',{pack,assetRevision:'1',modelSettings:onlineModel,instanceId:'search',textOnly:true});
  const ordinary = (body:any) => { expect(body.tools).toBeUndefined();return completion('好呀'); };
  await chat('chat.send',{text:'海边有一座蓝色灯塔'},ordinary);
  for(let i=0;i<6;i++) await chat('chat.send',{text:'早安'+i},ordinary);
  const sent:any[]=[];
  const result=await chat('chat.send',{text:'查找之前的聊天记录'},body=>{
    sent.push(body);
    if(sent.length===1) return {choices:[{finish_reason:'tool_calls',message:{content:null,tool_calls:[{
      id:'lookup',type:'function',function:{name:'search_conversation',arguments:'{"query":"蓝色灯塔"}'},
    }]}}]};
    return completion('记得海边的灯塔');
  });
  expect(sent).toHaveLength(2);
  expect(sent[0].tools.map((t:any)=>t.function.name)).toContain('search_conversation');
  expect(sent[0].stream).toBeUndefined();expect(sent[1].stream).toBe(true);expect(sent[1].tools).toBeUndefined();
  expect(sent[1].messages.at(-1)).toMatchObject({role:'tool',tool_call_id:'lookup'});
  expect(sent[1].messages.at(-1).content).toContain('蓝色灯塔');
  expect(result.view.messages).toHaveLength(16);
  expect(result.view.messages.at(-1).text).toBe('记得海边的灯塔');
  await chat('session.create',{title:'独立',memoryPolicy:'isolated'});
  await chat('chat.send',{text:'查找之前的聊天记录'},body=>{
    expect(JSON.stringify(body)).not.toContain('蓝色灯塔');return ordinary(body);
  });
});

test('IM sends persist independently, collect corrections, ignore stale transport and allow retry', async () => {
  const call = boot();
  const config = { pack, instanceId:'im', assetRevision:'1', modelSettings:onlineModel };
  await call('runtime.start', config);
  const first = await call('chat.accept', {text:'星期五见'});
  const second = await call('chat.accept', {text:'等等，改周六'});
  expect(second.view.messages.map(row=>row.text)).toEqual(['星期五见','等等，改周六']);
  expect((await call('chat.send', {acceptedId:first.view.acceptedId})).view.messages).toHaveLength(2);
  const reloaded = boot();
  await reloaded('runtime.start', {...config,saved:second.save});
  const params = {acceptedId:second.view.acceptedId};
  const failed = await reloaded('chat.send', params, () => ({choices:[]}));
  expect(failed.view.messages).toHaveLength(2);
  const result = await reloaded('chat.send', params, request => {
    expect(JSON.stringify(request)).toContain('星期五见');
    expect(JSON.stringify(request)).toContain('等等，改周六');
    return completion('周六见！');
  });
  expect(result.view.messages.map(row=>row.text)).toEqual(['星期五见','等等，改周六','周六见！']);
  expect(result.view.messages[2].turnId).toEqual(result.view.messages[1].turnId);
});

test('group delivery consumes the same multi-speaker contract before runtime startup', async () => {
  const call = boot();
  const participants = [{characterId:'demo.one',name:'甲'},{characterId:'demo.two',name:'乙'}];
  const record = {topic:'散步',participants,lines:[{speaker:'user',text:'@乙 等会儿',id:'u'}]};
  const content = JSON.stringify({beats:[{speaker:'demo.two',text:'没问题',typingMs:420},{speaker:'demo.one',action:'点头'}],continue:false});
  const {view} = await call('group.delivery',{record,content});
  expect(view.beats.map(row=>row.name)).toEqual(['乙','甲']);
  expect(view.beats[0].delayMs).toBe(420);
  const slow = await call('group.delivery',{record,content,replySpeed:'slow'});
  expect(slow.view.beats[0].delayMs).toBe(900 + 3 * 45);
  const fast = await call('group.delivery',{record,content,replySpeed:'fast'});
  expect(fast.view.beats[0].delayMs).toBe(0);
  expect(view.beats[1].text).toBe('（点头）');
  expect(view.continue).toBe(false);
});

test('interrupting a live stream cancels its draft and keeps private memory commands out of sync',async()=>{
  const call = boot();
  await call('runtime.start',{ pack, instanceId:'im-cancel', assetRevision:'1', modelSettings:onlineModel });
  const first = await call('chat.accept',{text:'等一下'});
  const cancelled = await call('chat.send',{acceptedId:first.view.acceptedId},(_,push)=>{
    push('过期消息');
    return {superseded:true};
  });
  expect(cancelled.view.messages.map(row=>row.text)).toEqual(['等一下']);
  expect(cancelled.view.notice).toBeFalsy();
  const note = await call('chat.accept',{text:'记住：我喜欢柠檬茶'});
  expect(note.view.localReply).toBe(true);
  expect(note.view.memories.some(item=>item.text.includes('柠檬茶'))).toBe(true);
  const scope = {kind:'messages',characterId:pack.manifest.characterId,version:pack.manifest.packageVersion,sessionId:'default'};
  expect((await call('sync.read',{scope})).view.value.rows.map(item=>item.text)).toEqual(['等一下']);
  const result = await call('chat.send',{acceptedId:note.view.acceptedId});
  expect(result.view.memories.some(item=>item.text.includes('柠檬茶'))).toBe(true);
  expect((await call('sync.read',{scope})).view.value.rows.map(item=>item.text)).toEqual(['等一下']);
});


test('speed changes first and later timers, keeping only unsent lines for one new request', async () => {
  const now = Date.now();
  const delays: number[] = [];
  const call = boot(() => now, ms => delays.push(ms) > 1);
  await call('runtime.start', {pack, instanceId:'paced', assetRevision:'1', modelSettings:onlineModel});
  const send = async (text:string, replySpeed:string, answer:(body:any)=>any) => {
    const receipt = await call('chat.accept',{text,replySpeed});
    expect(receipt.view.collectMs).toBe(replySpeed === 'slow' ? 420 : 0);
    return call('chat.send',{acceptedId:receipt.view.acceptedId,replySpeed},answer);
  };
  const first = await send('晚上呢','slow',()=>completion('第一份草稿'));
  expect(first.view.messages.map(row=>row.text)).toEqual(['晚上呢']);
  const second = await send('还是明天','fast',body=>{
    expect(JSON.stringify(body)).toContain('第一份草稿');
    return plannedCompletion('await-user',['好的','第二份草稿']);
  });
  expect(delays).toEqual([900 + 5 * 45]);
  expect(second.view.nextMessage.due).toBe(now);
  expect(JSON.stringify(second.save)).not.toContain('第二份草稿');
  const final = await send('午后','slow',body=>{
    expect(JSON.stringify(body)).not.toContain('第一份草稿');
    expect(JSON.stringify(body)).toContain('第二份草稿');
    return completion('没问题');
  });
  expect(final.view.messages.map(row=>row.text)).toEqual(['晚上呢','还是明天','好的','午后','没问题']);
  expect(JSON.stringify(final.save)).not.toContain('份草稿');
});

test('SQLite v1 migration, incremental commits, history, filtered sync writes and isolated import', async () => {
  const params = { pack, instanceId: 'legacy', assetRevision: 'fixture' };
  const legacy = boot();
  await legacy('runtime.start', params);
  const {save} = await legacy('chat.send', {text: '旧记录'});
  const [{ info: session, messages }] = save.sessions;
  const saved = { ...save, version: 1, session, messages, sessions: undefined };
  const call = boot();
  const opened = await call('runtime.start', {...params, saved, storage:'sqlite-v1', revision: 0, instanceId: 'migration'});
  expect(opened.save.sessions[0].additions).toEqual(messages);
  expect(opened.save.sessions[0].messages).toBeUndefined();
  const next = await call('chat.send', { text: '新记录' });
  expect(next.save.sessions[0].additions).toHaveLength(2);
  const flushed = await call('runtime.save');
  expect(flushed.save.revision).toBe(2);
  expect(flushed.save.sessions[0].additions).toBeEmpty();
  const scope = { kind: 'messages', characterId: pack.manifest.characterId, version: pack.manifest.packageVersion, sessionId: 'default' };
  const snapshot = (await call('sync.read', {scope})).view.value;
  const rows = [{id:'a',text:'测试',time:0,role:'user',debug:'omit'}, {id:'b',text:'回复',time:1,role:'assistant'}];
  const ids = ['a','b', ...snapshot.rows.map(row => row.id)];
  const merged = await call('sync.apply', {scope, value:{info:snapshot.info, expected:snapshot.revision, ids, rows}});
  expect(merged.save.sessions[0].order).toEqual(ids);
  expect(merged.save.sessions[0].additions[0].debug).toBeUndefined();
  const file = {format:'desket.chat',version:1,characterId:scope.characterId,sessions:[{title:'便笺',messages:rows}]};
  await expect(call('session.import',{file:JSON.stringify({...file,characterId:'wrong'})})).rejects.toThrow();
  const restored = await call('session.import',{file:JSON.stringify(file)});
  expect(restored.view.session.id).toBe('default');
  expect(restored.save.sessions).toHaveLength(2);
  expect(restored.save.sessions[1].info.memoryPolicy).toBe('isolated');
  expect(restored.save.sessions[1].additions[0].debug).toBeUndefined();
  expect(restored.save.sessions[1].additions[0].id).not.toBe('a');
});
