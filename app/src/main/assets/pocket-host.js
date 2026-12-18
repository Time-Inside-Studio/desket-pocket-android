(() => {
  const core = globalThis.DesketCore;
  const profileId = 'pocket-local-v1';
  const actions = new Set(['feed', 'play', 'rest']);
  const transcriptLimit = 500;
  const visibleLimit = 24;
  let clock;
  let runtime;
  let scope;
  let role;
  let roles;
  let manifest;
  let appearance;
  let state;
  let session;
  let messages;
  let sessions;
  let sessionRules;
  let companion;
  let book;
  let wardrobe;
  let tryingOn = false;
  let wardrobeCatalog;
  let wardrobeCache;
  let appearanceSession;
  let presets;
  let profile;
  let facts;
  let persona;
  let model;
  let pendingTransport;
  let wakeTransport;
  let hashText;
  let publish;
  let replyId = '';
  let status = '';
  let edgePose = '';
  let historyOffset = 0;
  let dirty = false;
  const packets = [];
  const timers = new Map();

  const tabs = new Set(['outfit', 'headwear', 'pose', 'expression']);
  const memoryPorts = () => ({ hash: hashText, randomId: scope.platform.newId, byteLength: text => bytes(text) });
  function bytes(text) {
    return Array.from(text).reduce((size, character) => {
      const code = character.codePointAt(0);
      return size + (code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4);
    }, 0);
  }

  function stableKey(text) {
    let left = 2166136261, right = 2654435761;
    for (const char of text.normalize('NFKC').trim()) {
      left = Math.imul(left ^ char.codePointAt(0), 16777619);
      right = Math.imul(right ^ char.codePointAt(0), 2246822519);
    }
    return [left, right].map(value => (value >>> 0).toString(16).padStart(8, '0')).join('');
  }

  function schedule(delay, invoke) {
    const key = Symbol();
    timers.set(key, { at: clock.mono + delay, invoke });
    return () => timers.delete(key);
  }

  const host = core.createHostProtocol({
    dispatch,
    write: packet => packets.push(packet),
    scheduleTimeout: (_, expire) => schedule(5000, expire),
  });

  function view() {
    return {
      name: manifest.name,
      hunger: state.hunger,
      energy: state.energy,
      cleanliness: state.cleanliness,
      sleeping: roles.sleeping(state),
      status,
      replyId,
      edgePose,
      historyOffset,
      historyTotal: messages.length,
      ...(historyOffset ? { historyPage: messages.slice(Math.max(0, messages.length - historyOffset - visibleLimit), messages.length - historyOffset) } : {}),
      messages: messages.slice(-visibleLimit),
      session,
      sessions: [...sessions.values()].map(value => value.info).sort((left, right) => Number(right.pinned) - Number(left.pinned) || right.updatedAt - left.updatedAt),
      character: { id: manifest.characterId, version: manifest.packageVersion, identity: profile.identity,
        styleRules: profile.styleRules || [], relationships: profile.relationships || [], preferences: state.character,
        worldview: profile.worldview || [], facts: facts.slice(0, 100).map(({ topic, text }) => ({ topic, text })) },
      memories: core.memoryRecall.items(companion.memories.slice(-100)),
      memorySettings: { automatic: companion.automaticMemory, pending: companion.pending.length,
        due: !!model.memoryModel && core.memoryRuntime.extractionDue(companion) },
      events: companion.events,
      reminders: companion.events.flatMap(event => {
        let occurrence = core.importantEvents.occurrence(event, clock.wall);
        if (event.annual && occurrence !== null && occurrence < clock.wall) occurrence = core.importantEvents.occurrence(event, clock.wall + 86400001);
        if (occurrence === null || occurrence < clock.wall) return [];
        return [{ id: event.id, title: event.title, time: occurrence - event.remindMinutes * 60000,
          occurrence, revision: event.revision }];
      }),
      book: { enabled: book.enabled, budget: book.budget, entries: book.entries.map(({ id, title, enabled }) => ({ id, title, enabled })) },
      model,
      wardrobe: wardrobeView(),
    };
  }

  function snapshot() {
    return { version: 2, characterId: manifest.characterId, state, activeSessionId: session.id,
      sessions: [...sessions.values()], companion, book };
  }

  function setSession(record) {
    if (session?.id !== record.info.id) historyOffset = 0;
    session = record.info;
    messages = record.messages;
    state.history = record.history;
  }

  function storeSession() {
    sessions.set(session.id, { info: session, messages, history: state.history });
  }

  function wardrobeView() {
    const draft = wardrobe.view();
    if (!draft.draft) { wardrobeCache = null; return null; }
    const key = JSON.stringify([draft, state.settings, state.energy < 18]);
    if (wardrobeCache?.key === key) return wardrobeCache.value;
    const { tab, previewPose, fixPose } = draft.draft;
    const candidate = roles.validateSettings(wardrobe.candidate(), state.settings);
    const poses = Object.entries(role.composition.poseNames).map(([id, label]) => ({ id, label,
      enabled: !!appearance.composition.poses[id]?.bodies[candidate.outfit] }));
    const cards = wardrobeCatalog.build(tab, candidate, state.settings, previewPose, presets);
    const preview = scene(null, candidate, null, true);
    for (const card of cards) {
      if (!card.enabled) continue;
      const option = roles.validateSettings({ ...candidate, ...card.patch, pose: card.previewPose || previewPose }, state.settings);
      const thumbnail = card.selected ? preview : scene(null, option, null, true);
      card.thumbnail = tab === 'expression' && !appearance.composition.poses[thumbnail.pose]?.back
        ? faceThumbnail(thumbnail) : thumbnail;
    }
    const value = { ...draft, poses, previewPose, fixPose, tab, cards, preview };
    wardrobeCache = { key, value };
    return value;
  }

  function faceThumbnail(frame) {
    const face = frame.pool.filter(layer => layer.dynamic);
    const left = face.length ? Math.min(...face.map(layer => layer.x)) : 0;
    const top = face.length ? Math.min(...face.map(layer => layer.y)) : 0;
    const right = face.length ? Math.max(...face.map(layer => layer.x + layer.width)) : frame.width;
    const bottom = face.length ? Math.max(...face.map(layer => layer.y + layer.height)) : frame.height;
    const margin = Math.max(right - left, bottom - top) * .4;
    const fallback = bottom - top > frame.height * .58;
    const originX = fallback ? 0 : Math.max(0, Math.floor(left - margin));
    const originY = fallback ? 0 : Math.max(0, Math.floor(top - margin));
    return { ...frame, width: fallback ? frame.width : Math.max(1, Math.min(frame.width, Math.ceil(right + margin)) - originX),
      height: fallback ? Math.ceil(frame.height * .58) : Math.max(1, Math.min(frame.height, Math.ceil(bottom + margin)) - originY),
      pool: frame.pool.map(layer => ({ ...layer, x: layer.x - originX, y: layer.y - originY })) };
  }

  function renderPose(settings, preview) {
    if (!preview && !tryingOn && edgePose && !roles.sleeping(state)) return edgePose;
    if (preview || !roles.sleeping(state)) return settings.pose;
    return appearance.composition.poses.sitting ? 'sitting' : role.composition.defaults.pose;
  }

  function overlayEdge(pose) {
    if (pose != null && !['standing', 'sitting'].includes(pose)) throw Error('边缘姿态无效');
    if (pose) {
      const art = appearance.composition;
      const settings = role.composition.poseSettings(presets, state.settings, pose);
      if (tryingOn || roles.sleeping(state) || !settings || !art.poses[pose]?.bodies[settings.outfit] ||
          appearanceSession.locks.pose && appearanceSession.settings.pose !== pose) return view();
      const { body } = role.composition.resolve(appearance, settings, pose);
      const edit = role.composition.resolveEdit(presets, settings, settings.outfit, pose);
      if (!art.assets[body] || art.assets[body].restricted || presets.assetPrivacy?.[body] ||
          edit && role.composition.projectRestricted(presets, edit)) return view();
    }
    edgePose = pose || '';
    publish({ kind: 'state', payload: scene() });
    return view();
  }

  function scene(animation, settings = state.settings, speech, preview = false) {
    const sleeping = !preview && roles.sleeping(state);
    const pose = renderPose(settings, preview);
    settings = role.composition.poseSettings(presets, settings, pose) || settings;
    const selected = role.composition.resolve(appearance, settings, pose);
    const { assets } = appearance.composition;
    const project = role.composition.resolveEdit(presets, settings, selected.settings.outfit, selected.pose);
    const { contentTop = 0 } = selected.info;
    const { width, height } = project || selected.info;
    const family = (base, outfits) => outfits ? outfits[selected.settings.outfit] || { neutral: base?.neutral } : base || {};
    const eyeMaps = family(selected.info.runtimeEyes, selected.info.runtimeEyesByOutfit);
    const mouthMaps = family(selected.info.runtimeMouths, selected.info.runtimeMouthsByOutfit);
    const manual = !sleeping && settings.expression === 'custom';
    const preset = core.expression.profiles[settings.expression];
    const speaking = !preview && !sleeping && !selected.info.back &&
      (Object.values(eyeMaps).some(Boolean) || Object.values(mouthMaps).some(frames => frames?.some(Boolean)));
    const shown = sleeping ? core.expression.profiles.sleep : preset || core.expression.profiles[state.energy < 18 ? 'tired' : 'neutral'];
    const emotions = speaking ? [...new Set(['neutral', ...Object.keys(core.expression.profiles)])].slice(0, 32) : [];
    const unit = 100 / Math.max(width, height);
    const ir = core.compilePresentationIR({ width: Math.max(1, Math.round(width * unit)),
      height: Math.max(1, Math.round(height * unit)), contentTop, pose: selected.pose,
      outfit: selected.settings.outfit, substate: role.composition.activeSubstate(presets, settings),
      assetRevision: 1, allowRestricted: false, anchors: {} }, {
      idle: shown, blink: speaking && !!eyeMaps.blink, gaze: speaking && !manual && !preset && state.energy >= 18 && !!(eyeMaps['look-left'] || eyeMaps['look-right']),
      emotions, select: emotion => {
        const resting = { ...(core.expression.profiles[emotion] || shown), dialogue: true };
        return { resting, speaking: animation === 'eat' ? { ...resting, mouth: 'eat' } : resting };
      },
      allowed: id => !!assets[id] && !assets[id].restricted && !presets.assetPrivacy?.[id],
      layers: sample => {
        const eye = sample.eyes.replace(/^eyes-/, '');
        const custom = manual && !sample.dialogue;
        const extras = selected.info.back ? {} : {
          eyes: (custom && selected.info.expressionEyes?.[settings.expressionEyes]) || eyeMaps[custom ? 'neutral' : eye] || eyeMaps.neutral,
          mouth: (() => {
            const [, family, index] = /^(.*?)(?:-([12]))?$/.exec(sample.mouth);
            return (custom && selected.info.expressionMouths?.[settings.expressionMouth]) || mouthMaps[custom ? 'neutral' : family]?.[Number(index || 0)] || mouthMaps.neutral?.[0];
          })(),
          blush: (custom ? settings.expressionBlush : sample.blush) && (selected.info.expressionBlush?.[sample.blushVariant] || selected.info.runtimeBlush),
        };
        const standard = [...selected.ids, ...Object.values(extras).filter(Boolean)].filter(id => assets[id]);
        const mapped = (assetId, layer = {}) => {
          const { x, y, width, height } = assets[assetId];
          const left = project ? (project.width - width) / 2 + (layer.x || 0) : x;
          const top = project ? (project.height - height) / 2 + (layer.y || 0) : y;
          return { assetId, x: left * unit, y: top * unit, width: width * unit, height: height * unit,
            rotation: layer.rotation || 0, scale: layer.scale ?? 1, opacity: layer.opacity ?? 1,
            dynamic: Object.values(extras).includes(assetId) || layer.frames?.length > 1,
            ...(!preview && layer.frames?.length > 1 ? { frames: layer.frames, fps: Math.max(1, Math.min(24, Math.round(project.states[0].fps || 8))) } : {}) };
        };
        if (!project?.states?.[0]?.layers?.length) return standard.sort((left, right) => assets[left].order - assets[right].order).map(id => mapped(id));
        const slots = { ...extras, body: selected.body,
          headwear: selected.info.headwear?.[settings.headwear], waist: selected.info.waist?.[settings.waist] };
        for (const key of ['headwear', 'waist']) if (!selected.ids.includes(slots[key])) delete slots[key];
        return project.states[0].layers.flatMap(layer => {
          if (layer.visible === false) return [];
          const id = layer.follow ? slots[layer.slot] : layer.frames?.find(frame => assets[frame]);
          return id && assets[id] ? [mapped(id, layer.follow ? { ...layer, frames: [] } : layer)] : [];
        });
      },
    });
    if (preview) return ir;
    const valid = value => ({ happy: 'amused', sad: 'concern' })[value] || (Object.hasOwn(core.expression.profiles, value) ? value : 'neutral');
    const enter = speech && valid(speech.face?.reaction || speech.emotion || speech.expression || core.expression.infer(speech.text));
    const settle = speech && valid(speech.face?.settle || speech.emotion || speech.expression || enter);
    const expression = speech && speaking ? { id: speech.id, version: 1, seq: 0, elapsed: 0, offset: 0, speaking: true,
      ended: false, phase: 'play', active: true, dialogue: true, silent: false, policy: false, minimumMs: 0,
      priority: '', enter, settle, segments: core.expression.segments(speech.text)
        .map(({start, end, emotion, sweat}) => ({start, end, emotion: speech.face || speech.emotion || speech.expression ? settle : emotion, sweat})) } : undefined;
    return { ...ir, mirror: false, nativeAnimation: { sleeping, energy: state.energy, speechAnimation: animation || '',
      ...(expression ? { expression } : {}) }, tracks: [] };
  }

  function update(result) {
    if (result?.text) { status = result.text; replyId = scope.platform.newId(); }
    const speech = result?.text ? { ...result, id: replyId } : null;
    const preview = tryingOn && wardrobe.candidate();
    publish({ kind: 'state', payload: scene(result?.animation, preview ? roles.validateSettings(preview, state.settings) : state.settings, speech) });
    dirty = true;
    return view();
  }

  async function start(params) {
    if (runtime) throw Error('pocket-already-started');
    const { pack, saved, instanceId, assetRevision, modelSettings } = params;
    manifest = pack.manifest;
    appearance = pack.appearance;
    if (saved && (saved.characterId !== manifest.characterId || !saved.state ||
      (saved.version === 1 ? !Array.isArray(saved.messages) || !saved.session?.id : saved.version !== 2 || !Array.isArray(saved.sessions)))) {
      throw Error('角色存档格式无效');
    }
    const documents = {
      dialogue: { lines: [] },
      facts: { facts: [], evidence: {} },
      relationship: { id: 'companion', label: '伙伴', instruction: '以日常陪伴的方式相处。', sceneInstruction: '', branch: 'none', groups: [] },
      canonRules: { sceneTerms: { home: '日常' }, outfitScene: {}, gates: {}, groupGates: {} },
      interactionDialogue: { outfits: {}, actions: {}, defaults: {}, evidence: {} },
      layeredDialogue: { outfits: {}, back: {} },
      ...pack,
    };
    profile = documents.profile;
    facts = documents.facts.facts || [];
    persona = documents.persona;
    hashText = stableKey;
    model = modelSettings ?? { baseUrl: '', model: '', enabled: false, hasKey: false };
    const segmenter = new Intl.Segmenter('zh-CN', { granularity: 'grapheme' });
    const boundaries = text => new Set([0, ...Array.from(segmenter.segment(text), part => part.index + part.segment.length)]);
    const { characterId, packageVersion } = manifest;
    const identity = { characterId, packageVersion };
    let nextId = 0;
    const platform = {
      now: () => clock.wall,
      monotonicMs: () => clock.mono,
      newId: () => instanceId + '-' + ++nextId,
      schedule,
      readResource(key, context) {
        if (context.pack.characterId !== characterId || context.pack.packageVersion !== packageVersion || !Object.hasOwn(documents, key)) {
          throw Error('pocket-invalid-resource');
        }
        return documents[key];
      },
    };
    publish = core.createPresentationStream(instanceId, event => host.send('presentation.event', event), { plans: true });
    let startupError;
    runtime = core.createCoreRuntime({ platform, registry: core.createRuntimeRegistry(),
      onError(stage, error) { if (stage === 'start') startupError = error; }, binding: {
      pack: identity, profile: { characterId, profileId }, instance: { ...identity, profileId, instanceId },
    }, create(runtimeScope) {
      scope = runtimeScope;
      return {
        start() {
          role = core.createRoleDialogue({ manifest, platform: scope.platform, hash: () => assetRevision, boundaries });
          scope.own(() => role.composition.dispose());
          scope.own(() => role.interaction.dispose());
          const daily = core.createDaily({ behavior: pack.behavior, canon: role.canon });
          const services = { ...role, daily };
          roles = core.createRoleState({ characterId, persona: pack.persona, service: key => services[key], now: platform.now,
            appearance: role.composition, art: appearance.composition, expressions: core.expression.names, adapter: manifest.runtime.adapter });
          state = roles.normalize(saved?.state);
          roles.advance(state, clock.wall, true);
          sessionRules = core.createSessionRules(scope.platform);
          const initial = saved?.session ?? sessionRules.initial();
          const records = saved?.sessions ?? [{ info: initial, messages: saved?.messages ?? [], history: state.history }];
          sessions = new Map(records.map(entry => [entry.info.id, entry]));
          setSession(sessions.get(saved?.activeSessionId ?? initial.id) ?? sessions.values().next().value ?? { info: initial, messages: [], history: [] });
          storeSession();
          companion = saved?.companion ?? core.companionStore.defaults();
          book = saved?.book ? core.worldbook.validate(saved.book, characterId) : core.worldbook.empty(characterId);
          presets = pack.presets ?? { entries: {}, substates: {} };
          const substates = core.createSubstateCatalog({ name: manifest.name, profile, manifest: appearance,
            assets: Object.entries(appearance.composition.assets).map(([id, asset]) => ({ ...asset, id, source: asset.file })),
            composition: role.composition, fileExists: file => Object.values(appearance.composition.assets).some(asset => asset.file === file) });
          const character = core.createCharacterState({ state: roles, composition: role.composition, substates, presets, nextId: platform.newId,
            pack: { manifest, read: key => documents[key], catalog: () => ({ assets: Object.entries(appearance.composition.assets).map(([id, asset]) => ({ ...asset, id, source: asset.file })) }),
              file(file) { if (!Object.values(appearance.composition.assets).some(asset => asset.file === file)) throw Error('素材缺失'); } } });
          appearanceSession = new character.CharacterSession(state.settings, 'home', state.settings.pose, 'pocket');
          wardrobeCatalog = core.createWardrobeCatalog({ composition: role.composition, appearance, rules: pack.appearanceRules,
            expression: core.expression, text: key => ({ shoesOn: '穿鞋', shoesOff: '脱鞋', auto: '自动表情', blush: '脸红',
              waist: '腰饰', eyes: '眼睛', mouth: '嘴型', front: '切至正面' })[key] || key });
          wardrobe = core.createWardrobeDraft({ current: () => state.settings, blocked: () => false, apply(patch) {
            appearanceSession.sync(state.settings, presets);
            const event = appearanceSession.prepareManual(platform.newId(), patch, presets);
            if (!event || !appearanceSession.validatePlan([event], presets) || !appearanceSession.commit(event.id, event.revision)) {
              return { error: '当前角色没有可应用的搭配或素材。' };
            }
            state.settings = appearanceSession.settings;
            edgePose = '';
            return { ok: true };
          } });
          scope.own(() => wardrobe.dispose());
          publish({ kind: 'describe', payload: scene() });
        },
        activity(suspended, now) {
          if (!suspended) roles.advance(state, now, true);
          publish({ kind: 'activity', payload: { active: !suspended } });
        },
        save() { dirty = true; },
      };
    } });
    const ready = await runtime.ready;
    if (ready.phase !== 'ready') throw Error(`${manifest.name} 启动失败：${startupError?.message || ready.reasonCode}`);
    return view();
  }

  function chat(text, signal) {
    const request = core.admitDialogue(text, { name: manifest.name });
    if (request.error) return { ...view(), notice: request.error };
    return core.runDialogue(request.input, { channel: 'pocket' }, {
      now: scope.platform.now, newId: scope.platform.newId, signal,
      current: runtime.accepting, sessions: () => ({
        active: () => session,
        append(id, rows) {
          if (id !== session.id) throw Error('pocket-invalid-session');
          historyOffset = 0;
          messages = [...messages, ...rows].slice(-transcriptLimit);
          session = sessionRules.append(session, rows);
          dirty = true;
        },
      }),
      history: () => state.history, pending() {}, config: () => ({ model: model.enabled ? model.model : 'local-dialogue' }),
      async generate(request) {
        roles.advance(state);
        if (model.enabled) {
          const text = await core.generateDialogue({ config: { ...request.config, ...state.character,
            prompt: model.prompt || '', worldbook: book, timelineOrder: session.timelineOrder, sessionSummary: session.summary,
            memories: session.memoryPolicy === 'isolated' ? [] : recall(request.prepared.text) },
            history: request.history, text: request.prepared.text, stats: state, onResult: request.onResult }, {
            now: scope.platform.now, adapter: manifest.runtime.adapter, persona: persona ?? {
              roleInstruction: '', evidenceInstruction: '', responseInstruction: '',
            }, canon: role.canon, mood: role.mood, touchDialogue: role.touchDialogue,
            request: body => transport(body, signal), note() {},
            text: { truncate: (value, limit) => value.slice(0, limit), MAX_TEXT: 2000, diagnostic: () => ({}), warning: '回复达到显示上限。' },
          });
          return { text, presentation: core.expression.segments(text) };
        }
        const line = roles.interact(state, 'hello');
        return { text: line.text, presentation: core.expression.segments(line.text) };
      },
      validatePresentation() {}, localPresentation: core.expression.segments,
      publish(_, assistant, history) {
        state.history = history ?? state.history;
        status = assistant.spokenText;
        storeSession();
      },
      remember(user, assistant, _plan, extract) {
        if (model.memoryModel && extract) {
          companion.routes.memory.enabled = true;
          core.memoryRuntime.recordChat(companion, user, recall(user.text).map(item => item.id), true, scope.platform.now);
        }
      },
    }).then(result => result.error ? { ...view(), notice: result.error } : update({ animation: 'talk', text: result.spokenText }));
  }

  function recall(query) {
    return core.memoryRecall.legacyRetrieve({ memories: companion.memories }, query, core.memoryRecall.tokens);
  }

  function transport(body, signal) {
    if (signal.aborted || pendingTransport) throw Error('模型请求已取消或正在进行');
    return new Promise((resolve, reject) => {
      pendingTransport = { body, resolve, reject };
      wakeTransport?.();
    });
  }

  function selectedEntry(id) { return book.entries.find(entry => entry.id === id); }

  function messageRevision(record) {
    return record ? `${record.info.messageCount}:${record.messages.at(-1)?.id ?? ''}` : '';
  }

  function messageSync(method, target, incoming) {
    const id = target.sessionId;
    if (method === 'sync.read' && id === undefined) {
      return { value: { sessions: [...sessions.values()].map(record => ({ id: record.info.id, revision: messageRevision(record) })) } };
    }
    const record = sessions.get(id);
    const revision = messageRevision(record);
    if (method === 'sync.read') {
      if (!record) return { value: { revision, rows: [] } };
      const { title, createdAt, memoryPolicy } = record.info;
      const rows = record.messages.map(({ id, role, text, time }) => ({ id, role, text, time }));
      return { value: { revision, info: { id, title, createdAt, memoryPolicy }, rows } };
    }
    if (incoming?.expected !== revision) throw Error('手机对话刚刚更新，请稍后同步');
    const { info, ids, rows } = incoming;
    if (info?.id !== id || typeof info.title !== 'string' || !Number.isSafeInteger(info.createdAt) ||
        !core.isSessionUpdateInput({ id, patch: { title: info.title, memoryPolicy: info.memoryPolicy } }) ||
        !Array.isArray(ids) || !ids.length || ids.length > transcriptLimit || new Set(ids).size !== ids.length ||
        !Array.isArray(rows) || rows.length > ids.length) throw Error('电脑会话格式无效');
    const previous = record?.messages ?? [];
    const known = new Map(previous.map(row => [row.id, row]));
    let added = 0;
    for (const row of rows) {
      if (typeof row?.id !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(row.id) || !ids.includes(row.id) ||
          !['user', 'assistant'].includes(row.role) || typeof row.text !== 'string' || !row.text.trim() ||
          row.text.length > 12000 || !Number.isSafeInteger(row.time) || row.time < 0) throw Error('电脑消息格式无效');
      const old = known.get(row.id);
      if (old) {
        if (old.text !== row.text || old.role !== row.role || old.time !== row.time) throw Error('同一条消息内容不同，已保留手机记录');
      } else {
        known.set(row.id, { id: row.id, role: row.role, text: row.text, time: row.time, channel: 'desktop' });
        added++;
      }
    }
    const ordered = ids.map(key => known.get(key));
    if (ordered.some((row, index) => row?.role !== (index % 2 ? 'assistant' : 'user')) || ordered.length % 2) {
      throw Error('电脑对话缺少完整的问答');
    }
    const retained = [...previous.filter(row => !ids.includes(row.id)), ...ordered].slice(-transcriptLimit);
    const base = record?.info ?? { ...sessionRules.create(sessions.size, { title: info.title, memoryPolicy: info.memoryPolicy }),
      id, createdAt: info.createdAt };
    const next = sessionRules.append(base, retained);
    next.messageCount = base.messageCount + added;
    next.updatedAt = Math.max(record?.info.updatedAt ?? 0, ...retained.map(row => row.time));
    const history = retained.slice(-12).map(row => ({ role: row.role, content: row.role === 'user' ? row.text.slice(0, 2000) : row.text }));
    const merged = { info: next, messages: retained, history };
    sessions.set(id, merged);
    if (id === session.id) setSession(merged);
    dirty = true;
    return view();
  }

  function manage(method, params, signal) {
    if (method === 'sync.read' || method === 'sync.apply') {
      const target = params.scope;
      if (target?.characterId !== manifest.characterId || target.version !== manifest.packageVersion) throw Error('请先启动同步目标角色及对应版本');
      if (target.kind === 'messages') return messageSync(method, target, params.value);
      if (!['preferences', 'worldbook'].includes(target.kind)) throw Error('同步范围无效');
      const preferences = target.kind === 'preferences';
      const current = preferences ? state.character : book;
      if (method === 'sync.read') return { value: current };
      const incoming = params.value;
      if (preferences) {
        const keys = ['address', 'relationship', 'catchphrase', 'notes'];
        if (!incoming || Object.keys(incoming).length !== keys.length || keys.some(key =>
          typeof incoming[key] !== 'string' || incoming[key].length > 600 || incoming[key].includes('\0'))) throw Error('相处偏好格式无效');
        state.character = roles.normalize({ ...state, character: incoming }).character;
      } else book = core.worldbook.validate(incoming, manifest.characterId);
      dirty = true;
      return view();
    }
    switch (method) {
      case 'session.create': {
        const info = sessionRules.create(sessions.size, params);
        setSession({ info, messages: [], history: [] });
        storeSession();
        break;
      }
      case 'session.select': {
        const value = sessions.get(params.id);
        if (!value) throw Error('会话不存在');
        setSession(value);
        break;
      }
      case 'session.update': {
        const record = sessions.get(params.id);
        if (!record || !core.isSessionUpdateInput({ id: params.id, patch: params.patch })) throw Error('会话设置无效');
        record.info = sessionRules.update(record.info, params.patch);
        if (session.id === params.id) setSession(record);
        break;
      }
      case 'session.history': {
        if (!Number.isSafeInteger(params.offset) || params.offset < 0 || params.offset >= Math.max(1, messages.length)) throw Error('消息位置已改变');
        historyOffset = params.offset;
        return view();
      }
      case 'session.delete': {
        if (sessions.size <= 1 || !sessions.has(params.id)) throw Error('请保留至少一个会话');
        sessions.delete(params.id);
        if (session.id === params.id) setSession(sessions.values().next().value);
        break;
      }
      case 'character.preferences': {
        const previous = state.character;
        state.character = roles.normalize({ ...state, character: { ...previous, ...params } }).character;
        break;
      }
      case 'memory.list': return { ...view(), memories: core.memoryRecall.items((params.query ? recall(params.query) : companion.memories).slice(-100)) };
      case 'memory.add': {
        if (typeof params.text !== 'string' || !params.text.trim() || params.text.length > 2000) throw Error('记忆正文须为 1–2000 字');
        if (!core.companionStore.putMemory(companion, { text: params.text, pinned: params.pinned === true, importance: 3 }, memoryPorts(), clock.wall)) throw Error('此记忆已被遗忘或达到容量上限');
        break;
      }
      case 'memory.delete': core.companionStore.forget(companion, params.id, memoryPorts()); break;
      case 'memory.update': return core.memoryRuntime.memoryCommand({ store: { data: companion }, cancel() {}, view,
        change(apply) { apply(companion); dirty = true; } }, 'memory:save', params,
      { assert() {}, memory: memoryPorts(), now: scope.platform.now });
      case 'memory.settings':
        companion.automaticMemory = params.enabled === true;
        if (!companion.automaticMemory) companion.pending = [];
        break;
      case 'memory.extract': return extractMemories(signal);
      case 'memory.remember': {
        const source = messages.find(row => row.id === params.sourceId && row.role === 'user');
        if (!source || session.id !== params.sessionId) throw Error('请在当前会话选择自己的消息');
        return extractMemories(signal, source);
      }
      case 'event.save': {
        const previous = companion.events.find(row => row.id === params.id);
        if (!previous && companion.events.length >= 200) throw Error('事件数量已达上限');
        const event = core.importantEvents.event({ ...params, channel: 'desktop' }, previous, true, scope.platform.newId);
        companion.events = [...companion.events.filter(row => row.id !== event.id), event];
        break;
      }
      case 'event.delete': companion.events = companion.events.filter(row => row.id !== params.id); break;
      case 'book.entry': return { ...view(), selectedEntry: selectedEntry(params.id) ?? null };
      case 'book.save': {
        const old = selectedEntry(params.id);
        const entry = { id: old?.id ?? scope.platform.newId(), title: params.title, content: params.content, enabled: params.enabled,
          keywords: params.keywords, always: params.always, priority: old?.priority ?? 0, timeline: old?.timeline };
        book = core.worldbook.validate({ ...book, entries: [...book.entries.filter(row => row.id !== entry.id), entry] }, manifest.characterId);
        break;
      }
      case 'book.delete': book = { ...book, entries: book.entries.filter(entry => entry.id !== params.id) }; break;
      case 'book.settings': book = core.worldbook.validate({ ...book, ...params }, manifest.characterId); break;
      default: return null;
    }
    dirty = true;
    return view();
  }

  async function extractMemories(signal, explicit) {
    if (!model.memoryModel) throw Error('请在设置的链接页配置记忆总结模型');
    const config = { model: model.memoryModel };
    await core.memoryRuntime.extractMemory({ enabled: true, busy: false, config,
      rows: () => core.memoryRuntime.extractionRows(companion, explicit?.text, explicit?.id, scope.platform.newId, scope.platform.now),
      request: async (route, rows) => {
        const response = await transport(core.modelRoutes.memoryBody(route, rows, core.importantEvents.day(clock.wall)), signal);
        const isValid = (name, value) => name === 'memoryEnvelope' ? Array.isArray(value?.memories) && value.memories.length <= 40 :
          typeof value?.text === 'string' && value.text.length <= 600 && typeof value.quote === 'string' && value.quote.length <= 2000 &&
          typeof value.sourceId === 'string' && (value.topics === undefined || Array.isArray(value.topics)) &&
          (value.importance === undefined || Number.isFinite(value.importance));
        return core.modelRoutes.memoryCandidates(core.modelRoutes.memoryEnvelope(response, isValid), rows, isValid);
      },
      live: () => !signal.aborted, epoch: () => 0, clearedVersion: () => 0, cancelReason: () => '',
      apply(result, source) {
        core.memoryRuntime.applyExtraction(companion, result, source, !!explicit, memoryPorts(), scope.platform.now,
          (event, memoryId, sourceId) => core.importantEvents.event({ ...event, memoryId, sourceId }, undefined, false, scope.platform.newId));
        dirty = true;
      }, pause() { if (!explicit) { companion.memoryPaused = true; dirty = true; } }, sync() {},
    }).catch(error => { if (explicit) throw error; status = error.message; });
    return { ...view(), ...(explicit ? { notice: '已整理，可在记忆和重要事件中查看' } : companion.memoryPaused ? { notice: status } : {}) };
  }

  async function dress(method, params) {
    if (method === 'wardrobe.open') wardrobe.open();
    else if (method === 'wardrobe.tab') {
      if (!tabs.has(params.tab)) throw Error('搭配分类无效');
      wardrobe.open(params.tab);
    } else if (method === 'wardrobe.select') {
      const card = wardrobeView()?.cards.find(option => option.id === params.id && option.enabled);
      if (!card) throw Error('搭配选项已变化');
      wardrobe.edit(card.patch);
      if (card.previewPose) wardrobe.pose(card.previewPose, card.previewPose !== state.settings.pose);
    } else if (method === 'wardrobe.pose') {
      if (!Object.hasOwn(role.composition.poseNames, params.pose)) throw Error('姿态无效');
      wardrobe.pose(params.pose, params.pose !== state.settings.pose);
    } else if (method === 'wardrobe.preview') {
      const settings = wardrobe.candidate();
      tryingOn = params.enabled === true && !!settings;
      publish({ kind: 'describe', payload: scene(null, tryingOn ? roles.validateSettings(settings, state.settings) : state.settings) });
    } else if (method === 'wardrobe.confirm') {
      tryingOn = false;
      wardrobe.confirm({ replace: true });
      await Promise.resolve();
      const failure = wardrobe.view().outcome?.error;
      return failure ? { ...view(), notice: failure } : update();
    } else if (method === 'wardrobe.close') {
      tryingOn = false;
      wardrobe.close();
      publish({ kind: 'describe', payload: scene() });
    } else throw Error('衣柜操作无效');
    return view();
  }

  async function dispatch(method, params) {
    if (method === 'runtime.start') return start(params);
    if (!runtime) throw Error('pocket-runtime-unavailable');
    if (method === 'runtime.activity') {
      await runtime.activity('background', !params.active);
      return params.active ? update() : view();
    }
    if (method === 'runtime.close') {
      await runtime.close();
      return null;
    }
    if (method === 'model.settings') {
      model = params;
      return view();
    }
    return scope.enqueue(({ signal }) => {
      if (method.startsWith('wardrobe.')) return dress(method, params);
      switch (method) {
        case 'runtime.save':
          dirty = true;
          return view();
        case 'role.refresh':
          roles.advance(state);
          return update();
        case 'overlay.edge': return overlayEdge(params.pose);
        case 'role.action':
          if (!actions.has(params.action)) throw Error('pocket-invalid-action');
          return update(roles.interact(state, params.action));
        case 'role.touch': {
          const requested = renderPose(state.settings, false);
          const selected = role.composition.poseSettings(presets, state.settings, requested) || state.settings;
          const pose = role.composition.resolve(appearance, selected, requested).pose;
          const part = role.interaction.partAt(params.x, params.y, { x: 0, y: 0, width: 1, height: 1 },
            appearance.composition.poses[pose].contentTop || 0, false, pose);
          return part ? update(roles.partInteract(state, part, clock.wall, pose)) : view();
        }
        case 'chat.send':
          return chat(params.action ? { dialogue: params.text, action: params.action } : params.text, signal);
        case 'presentation.resync':
          publish({ kind: 'resync', payload: { active: !runtime.view().suspended, frame: scene() } });
          return view();
        default: {
          const response = manage(method, params, signal);
          if (!response) throw Error('pocket-unknown-method');
          return response;
        }
      }
    });
  }

  let inFlight;
  let output = '';
  const terminal = async () => {
    await inFlight;
    inFlight = null;
    return JSON.stringify({ packets, ...(dirty ? { save: snapshot() } : {}) });
  };
  globalThis.PocketHost = Object.freeze({
    async receive(packet, time) {
      if (inFlight) throw Error('Core 请求正在进行');
      packets.length = 0;
      dirty = false;
      clock = time;
      for (const [key, timer] of timers) if (timer.at <= clock.mono) {
        timers.delete(key);
        timer.invoke();
      }
      inFlight = host.receive(packet);
      const waiting = new Promise(resolve => {
        wakeTransport = () => resolve(JSON.stringify({ transport: pendingTransport.body }));
        if (pendingTransport) wakeTransport();
      });
      const outcome = await Promise.race([inFlight.then(() => terminal()), waiting]);
      wakeTransport = null;
      return outcome;
    },
    async transportResult(reply) {
      if (!pendingTransport || !inFlight) throw Error('模型请求已结束');
      const request = pendingTransport;
      pendingTransport = null;
      if (reply.error) request.reject(Error(reply.error));
      else request.resolve(reply.body);
      return terminal();
    },
    async stage(task) { output = await task; return String(output.length); },
    read(offset) {
      let end = offset + 32768;
      const last = output.charCodeAt(end - 1);
      if (last >= 0xd800 && last <= 0xdbff) end--;
      return output.slice(offset, end);
    },
  });
})();
