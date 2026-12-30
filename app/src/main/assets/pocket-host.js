(() => {
  const core = globalThis.DesketCore;
  const profileId = 'pocket-local-v1';
  const actions = new Set(['feed', 'play', 'rest']);
  const archive = new core.ConversationIndex();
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
  let care;
  let careContext;
  let careRequest;
  let playback;
  const unsent = new core.UnsentReply();
  const draftScope = () => JSON.stringify([session.id, session.storyKey]);
  let superseded = false;
  let careTick;
  let careReady;
  let careDelivery;
  let book;
  let collection;
  let collectionWarning;
  let storyStates;
  let story;
  let storyWarning;
  let previewId = 0;
  const books = core.createCollectionWorldbook({ byteLength: bytes, randomUUID: () => scope?.platform.newId() ?? 'preview-' + ++previewId,
    hash: value => [0, 1, 2, 3].map(seed => stableKey(seed + JSON.stringify(value))).join('') });

  function collectionSnapshot(group) {
    if (!group?.worldbook) return null;
    const { base } = books.packageBase(group.id, group.name, group.worldbook);
    const workspace = { ...books.empty(base), spoilers: group.spoilers === true, enabled: group.enabled !== false };
    return { base, workspace, member: true, revision: group.revision };
  }

  function useCollection(group) {
    collection = null;
    collectionWarning = '';
    story = null;
    storyWarning = '';
    try { collection = collectionSnapshot(group); }
    catch (error) { collectionWarning = '集合世界书加载失败：' + error.message; }
    if (storyStates && group?.timeline) {
      try {
        const data = group.timeline;
        if (data.format === 'desket-story-timeline') {
          const member = Array.isArray(group.members)
            ? group.members.find(row => row.characterId === manifest.characterId)
            : null;
          if (data.collectionId !== group.id || (member?.entityId && member.entityId !== storyStates.entityId)) {
            throw Error('剧情资料身份冲突');
          }
          story = core.storyTimeline.compileTimeline(data).bind(storyStates, manifest.characterId);
        }
      } catch (error) {
        storyWarning = '故事进度加载失败：' + error.message;
      }
    }
  }
  let wardrobe;
  let tryingOn = false;
  let wardrobeCatalog;
  let wardrobeCache;
  let appearanceSession;
  let character;
  let decodeDialogue;
  let draftReply = '';
  let presets;
  let hasAdultContent = false;
  let profile;
  let facts;
  let persona;
  let model;
  let searchRejectedFor;
  let pendingTransport;
  let wakeTransport;
  let hashText;
  let publish;
  let replyId = '';
  let status = '';
  let edgePose = '';
  let historyOffset = 0;
  let changes, historyPage;
  function appendRows(id, before, rows) {
    changes?.append(id, rows);
    return trimTranscript([...before, ...rows]);
  }
  let journalQuery = '', journalSection = '', journalPage = 0;
  let lastMemoryId;

  function memoryTarget() {
    if (!model.enabled || !model.baseUrl || !model.memoryModel) return '';
    return hashText(JSON.stringify([model.baseUrl, model.memoryModel]));
  }

  function onlineMemory() {
    return core.memoryRuntime.onlineAllowed(companion, memoryTarget());
  }

  function reconcilePermission() {
    if (!onlineMemory()) core.memoryRuntime.settings(companion, { allowOnline: false });
  }

  function memoryView() {
    const journal = core.memoryRecall.journal(companion.memories, journalQuery, journalPage, clock.wall, journalSection);
    const notice = companion.memoryNotices !== false && session.memoryPolicy !== 'isolated'
      ? companion.memories.find(row => row.id === lastMemoryId && row.origin?.sessionId === session.id) : null;
    return {
      memories: journal.rows.map(row => ({ ...row, source: sessions.get(row.origin?.sessionId)?.info.title })),
      memorySettings: {
        query: journalQuery, section: journalSection, page: journal.page, pages: journal.pages, total: journal.total,
        automatic: companion.automaticMemory, pending: companion.pending.length, paused: companion.memoryPaused,
        useMemories: companion.useMemories !== false, notices: companion.memoryNotices !== false,
        allowOnline: onlineMemory(), available: !!memoryTarget(),
        due: session.memoryPolicy !== 'isolated' && onlineMemory() && companion.automaticMemory && core.memoryRuntime.extractionDue(companion),
        ...(notice ? { change: { id: notice.id, review: !!notice.review, updated: !!notice.supersedes } } : {}),
      },
    };
  }

  function discardSession(id, removeSaved) {
    const record = sessions.get(id);
    if (!record) throw Error('会话不存在');
    const next = JSON.parse(JSON.stringify(companion));
    core.memoryRuntime.clearSession(next, id, record.messages.map(row => row.id), removeSaved, memoryPorts());
    Object.assign(companion, next);
  }
  let dirty = false;
  const packets = [];
  const timers = new Map();

  const tabs = new Set(['outfit', 'headwear', 'pose', 'expression']);
  const memoryPorts = () => ({ hash: hashText, randomId: scope.platform.newId, byteLength: text => bytes(text) });
  function bytes(text) {
    let size = 0;
    for (const character of text) {
      const code = character.codePointAt(0);
      size += code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4;
    }
    return size;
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

  function proactiveDailyId() {
    const target = sessions.get(careContext.proactiveSessionId())?.info || session;
    return target.storyKey ? undefined : target.id;
  }

  function view() {
    const { reason, next, lastResult, replyKind } = care.status(careContext);
    const nextHour = new Date(clock.wall);
    nextHour.setMinutes(60, 0, 0);
    return {
      name: manifest.name,
      collectMs: core.imTiming.collectMs,
      ...(playback ? { nextMessage: { id: playback.rows[0].id, due: playback.due } } : {}),
      proactive: { dailySessionId: proactiveDailyId(), config: companion.proactiveConfig, reason, next, lastResult, replyKind, activeSession: companion.proactive?.activeSession || { id: session.id, mode: 'last-used' } },
      hunger: state.hunger,
      energy: state.energy,
      cleanliness: state.cleanliness,
      sleeping: roles.sleeping(state),
      sleepBoundary: state.sleepOverride?.until > clock.wall ? state.sleepOverride.until :
        roles.sleeping(state, nextHour.getTime()) !== roles.sleeping(state) ? nextHour.getTime() : 0,
      adultMode: state.settings.adultMode,
      hasAdultContent,
      status,
      replyId,
      edgePose,
      historyOffset,
      historyTotal: messages.length,
      ...(historyOffset ? { historyPage: changes ? historyPage : messages.slice(Math.max(0, messages.length - historyOffset - visibleLimit), messages.length - historyOffset) } : {}),
      messages: messages.slice(-visibleLimit),
      session,
      sessions: [...sessions.values()].map(value => value.info).sort((left, right) => Number(right.pinned) - Number(left.pinned) || right.updatedAt - left.updatedAt),
      character: { id: manifest.characterId, version: manifest.packageVersion, identity: profile.identity,
        styleRules: profile.styleRules || [], relationships: profile.relationships || [], preferences: state.character,
        worldview: profile.worldview || [], facts: facts.slice(0, 100).map(({ topic, text }) => ({ topic, text })) },
      ...memoryView(),
      events: companion.events,
      reminders: companion.events.flatMap(event => {
        let occurrence = core.importantEvents.occurrence(event, clock.wall);
        if (event.annual && occurrence !== null && occurrence < clock.wall) occurrence = core.importantEvents.occurrence(event, clock.wall + 86400001);
        if (occurrence === null || occurrence < clock.wall) return [];
        return [{ id: event.id, title: event.title, time: occurrence - event.remindMinutes * 60000,
          occurrence, revision: event.revision }];
      }),
      collectionWarning,
      storyChoices: story ? story.choices : [],
      storyError: storyWarning || '',
      collection: collection && { name: collection.base.name, enabled: collection.workspace.enabled,
        entries: collection.base.entries.filter(entry => !entry.spoiler || collection.workspace.spoilers).map(({ id, title }) => ({ id, title })) },
      book: { enabled: book.enabled, budget: book.budget, entries: book.entries.map(({ id, title, enabled }) => ({ id, title, enabled })) },
      model,
      wardrobe: wardrobe ? wardrobeView() : null,
    };
  }

  let stagedRestore;
  function snapshot() {
    if (stagedRestore) return stagedRestore;
    return { version: 2, characterId: manifest.characterId, state, activeSessionId: session.id,
      ...(changes ? changes.write(sessions.values()) : { sessions: [...sessions.values()] }), companion, book };
  }

  function setSession(record) {
    archive.clear();
    if (session?.id !== record.info.id) historyOffset = 0;
    session = record.info;
    messages = record.messages;
    state.history = record.history;
  }

  function storeSession() {
    sessions.set(session.id, { info: session, messages, history: state.history });
  }

  function wardrobePresets(pack) {
    const { presets: base = {}, wardrobe: extra = {}, clothing = {} } = pack;
    const entries = { ...base.entries, ...extra.entries, ...clothing.entries };
    const sources = [clothing, base, extra];
    const assetPrivacy = Object.fromEntries(sources.flatMap(source => Object.entries(source.assetPrivacy || {}).filter(([, restricted]) => restricted)));
    const scopes = new Set(sources.flatMap(source => Object.keys(source.substates || {})));
    const substates = Object.fromEntries([...scopes].map(scope => {
      const seen = new Set();
      const items = sources.flatMap(source => source.substates?.[scope] || []).filter(item => {
        if (typeof item?.id !== 'string' || !item.id || seen.has(item.id)) return false;
        seen.add(item.id);
        return true;
      });
      return [scope, items.map(item => {
        const { displayName, ...meta } = clothing.annotations?.[`${scope}:${item.id}`] || {};
        return { ...item, ...meta, id: item.id, name: displayName || item.name };
      })];
    }));
    return { ...base, entries, substates, assetPrivacy };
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
    const cards = wardrobeCatalog.build(tab, candidate, state.settings, previewPose, presets)
      .filter(card => tab !== 'outfit' || card.enabled);
    const states = new Map((presets.substates[`${previewPose}:${candidate.outfit}`] || []).map(item => [item.id, item]));
    const face = frame => tab === 'expression' && !appearance.composition.poses[frame.pose]?.back ? faceThumbnail(frame) : frame;
    const preview = face(scene(null, { ...candidate, pose: previewPose }, null, true));
    for (const card of cards) {
      const kind = card.id.split(':', 1)[0];
      if (kind === 'substate') {
        const item = states.get(card.id.slice('substate:'.length));
        const basic = !item || (item.opening !== 'open' && (item.bodyKind === 'normal' ||
          (!item.bodyKind && (item.wear || ['original', 'fixed'].includes(core.substateCatalog.group(item.name))))));
        card.section = basic ? '着装状态' : '特殊状态组合';
      } else {
        card.section = { outfit: '衣服', shoes: '鞋履', headwear: '头饰', waist: '腰饰', pose: '姿态',
          front: '表情', expression: '表情', eyes: '眼睛', mouth: '嘴型', blush: '脸红' }[kind] || kind;
      }
      if (!card.enabled) continue;
      const option = roles.validateSettings({ ...candidate, ...card.patch, pose: card.previewPose || previewPose }, state.settings);
      card.thumbnail = card.selected && card.id !== 'blush' ? preview : face(scene(null, option, null, true));
    }
    const comparison = tab === 'expression' ? face(scene(null, state.settings, null, true)) : undefined;
    const value = { ...draft, poses, previewPose, fixPose, tab, cards, preview, comparison };
    wardrobeCache = { key, value };
    return value;
  }

  function faceThumbnail(frame) {
    const face = frame.pool.filter(layer => layer.dynamic && layer.opacity > 0).map(layer => {
      const angle = layer.rotation * Math.PI / 180;
      const cosine = Math.abs(Math.cos(angle)), sine = Math.abs(Math.sin(angle));
      const width = (layer.width * cosine + layer.height * sine) * layer.scale;
      const height = (layer.height * cosine + layer.width * sine) * layer.scale;
      return { x: layer.x + (layer.width - width) / 2, y: layer.y + (layer.height - height) / 2, width, height };
    }).filter(part => part.height > 0 && part.width > 0 && part.height < frame.height * .55 && part.width < frame.width * .9 &&
      part.x < frame.width && part.y < frame.height && part.x + part.width > 0 && part.y + part.height > 0);
    const { anchorProfiles, poses } = appearance.composition;
    const pose = anchorProfiles?.poses?.[frame.pose], outfit = pose?.outfits?.[frame.outfit];
    const head = [outfit?.states?.[frame.substate], outfit?.defaults, pose?.defaults, anchorProfiles?.defaults, poses[frame.pose]?.anchors]
      .map(profile => profile?.head).find(point => point && [point.x, point.y].every(value => Number.isFinite(value) && value >= 0 && value <= 1));
    const start = Math.max(0, Math.min(.95, head ? head.y - .06 : frame.contentTop));
    let height = Math.max(1, Math.ceil(frame.height * Math.min(.42, (1 - start) * .5))), width = Math.min(frame.width, height);
    let originX = Math.max(0, Math.min(frame.width - width, Math.round(frame.width * (head?.x ?? .5) - width / 2)));
    let originY = Math.floor(start * frame.height);
    if (face.length) {
      const left = Math.min(...face.map(layer => layer.x));
      const top = Math.min(...face.map(layer => layer.y));
      const right = Math.max(...face.map(layer => layer.x + layer.width));
      const bottom = Math.max(...face.map(layer => layer.y + layer.height));
      const size = Math.ceil(Math.max(right - left, bottom - top, frame.height * .12) * 1.65);
      width = Math.min(frame.width, size);
      height = Math.min(frame.height, size);
      originX = Math.max(0, Math.min(frame.width - width, Math.floor((left + right - width) / 2)));
      originY = Math.max(0, Math.min(frame.height - height, Math.floor((top + bottom - height) / 2)));
    }
    return { ...frame, width, height,
      pool: frame.pool.map(layer => ({ ...layer, x: layer.x - originX, y: layer.y - originY })) };
  }

  function renderPose(settings, preview) {
    if (!preview && !tryingOn && edgePose && !roles.sleeping(state)) return edgePose;
    if (preview || !roles.sleeping(state)) return settings.pose;
    return appearance.composition.poses.sitting ? 'sitting' : role.composition.defaults.pose;
  }

  function changePrivacy(enabled) {
    if (typeof enabled !== 'boolean') throw Error('请选择素材显示范围');
    tryingOn = false;
    wardrobe?.close();
    wardrobeCache = null;
    edgePose = '';
    const settings = roles.validateSettings({ adultMode: enabled }, state.settings);
    if (!enabled) {
      settings.pantsReturn = null;
      for (const [outfit, choices] of Object.entries(settings.outfitSubstates)) {
        for (const pose of Object.keys(choices)) {
          choices[pose] = role.composition.activeSubstate(presets, settings, outfit, pose);
        }
      }
    }
    state.settings = settings;
    if (publish) {
      appearanceSession = new character.CharacterSession(settings, 'home', settings.pose, 'pocket');
      publish({ kind: 'describe', payload: scene() });
    }
    dirty = true;
    return view();
  }

  function assetAllowed(id, settings) {
    const asset = appearance.composition.assets[id];
    return !!asset && (settings.adultMode === true || !asset.restricted && !presets.assetPrivacy?.[id]);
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
      if (!assetAllowed(body, settings) || !settings.adultMode && edit && role.composition.projectRestricted(presets, edit)) return view();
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
      assetRevision: 1, allowRestricted: settings.adultMode === true, anchors: {} }, {
      idle: shown, blink: speaking && !!eyeMaps.blink, gaze: speaking && !manual && !preset && state.energy >= 18 && !!(eyeMaps['look-left'] || eyeMaps['look-right']),
      emotions, select: emotion => {
        const resting = { ...(core.expression.profiles[emotion] || shown), dialogue: true };
        return { resting, speaking: animation === 'eat' ? { ...resting, mouth: 'eat' } : resting };
      },
      allowed: id => assetAllowed(id, settings),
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
          const facial = ['eyes', 'mouth', 'blush'].includes(layer.slot) || Object.values(extras).includes(assetId);
          const placed = facial && layer.follow && !layer.x && !layer.y && project.width === selected.info.width && project.height === selected.info.height;
          const left = project && !placed ? (project.width - width) / 2 + (layer.x || 0) : x;
          const top = project && !placed ? (project.height - height) / 2 + (layer.y || 0) : y;
          return { assetId, x: left * unit, y: top * unit, width: width * unit, height: height * unit,
            rotation: layer.rotation || 0, scale: layer.scale ?? 1, opacity: layer.opacity ?? 1,
            dynamic: facial || !preview && layer.frames?.length > 1,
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
    const segments = speech && (speech.presentation || core.expression.segments(speech.text));
    const enter = speech && valid(speech.face?.reaction || speech.emotion || speech.expression || speech.presentation?.[0]?.emotion || core.expression.infer(speech.text));
    const settle = speech && valid(speech.face?.settle || speech.emotion || speech.expression || speech.presentation?.at(-1)?.emotion || enter);
    const expression = speech && speaking ? { id: speech.id, version: 1, seq: 0, elapsed: 0, offset: 0, speaking: true,
      ended: false, phase: 'play', active: true, dialogue: true, silent: false, policy: false, minimumMs: 0,
      priority: '', enter, settle, segments: segments.map(({start, end, emotion, sweat}) =>
        ({start, end, emotion: speech.face || speech.emotion || speech.expression ? settle : valid(emotion), sweat})) } : undefined;
    return { ...ir, mirror: false, nativeAnimation: { sleeping, energy: state.energy, speechAnimation: animation || '',
      ...(expression ? { expression } : {}) }, tracks: [] };
  }

  function update(result, textOnly = false) {
    dirty = true;
    if (!publish || textOnly) return view();
    if (result?.text) { status = result.text; replyId = scope.platform.newId(); }
    const speech = result?.text ? { ...result, id: replyId } : null;
    const preview = tryingOn && wardrobe.candidate();
    publish({ kind: 'state', payload: scene(result?.animation, preview ? roles.validateSettings(preview, state.settings) : state.settings, speech) });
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
    const segmenter = globalThis.Intl?.Segmenter && new Intl.Segmenter('zh-CN', { granularity: 'grapheme' });
    const boundaries = segmenter
      ? text => new Set([0, ...Array.from(segmenter.segment(text), part => part.index + part.segment.length)])
      : text => new Set(JSON.parse(globalThis.pocketGraphemeEnds(text)));
    decodeDialogue = core.createDialogueDecoder({ boundaries, maxText: 2000, diagnostic: () => ({}),
      validateDialogue(value) {
        if (!Array.isArray(value?.segments)) throw Error('模型返回的台词格式无效。');
      } });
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
    if (!params.textOnly) publish = core.createPresentationStream(instanceId, event => host.send('presentation.event', event), { plans: true });
    let startupError;
    runtime = core.createCoreRuntime({ platform, registry: core.createRuntimeRegistry(),
      onError(stage, error) { if (stage === 'start') startupError = error; }, binding: {
      pack: identity, profile: { characterId, profileId }, instance: { ...identity, profileId, instanceId },
    }, create(runtimeScope) {
      scope = runtimeScope;
      return {
        start() {
          role = core.createRoleDialogue({ manifest, platform: scope.platform, hash: () => assetRevision, boundaries });
          scope.own(() => archive.clear());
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
          if (params.storage === 'sqlite-v1') {
            changes = new core.TranscriptChanges(params.revision);
            for (const entry of records) {
              if (params.revision === 0) changes.append(entry.info.id, entry.messages);
              entry.messages = trimTranscript(entry.messages);
            }
            if (!params.revision) dirty = true;
          }
          sessions = new Map(records.map(entry => [entry.info.id, entry]));
          if (!sessions.size || sessions.size !== records.length || (saved?.activeSessionId && !sessions.has(saved.activeSessionId))) {
            throw Error('角色会话目录无效');
          }
          setSession(sessions.get(saved?.activeSessionId ?? initial.id) ?? sessions.values().next().value ?? { info: initial, messages: [], history: [] });
          storeSession();
          companion = saved?.companion ?? core.companionStore.defaults();
          reconcilePermission();
          setupCare();
          book = saved?.book ? core.worldbook.validate(saved.book, characterId) : core.worldbook.empty(characterId);
          storyStates = pack.storyStates ?? null;
          useCollection(pack.collection);
          presets = wardrobePresets(pack);
          hasAdultContent = !!pack.appearanceRules.restrictedOutfits?.length ||
            Object.values(appearance.composition.assets).some(asset => asset.restricted) ||
            Object.keys(presets.assetPrivacy).length > 0 ||
            Object.values(presets.entries).some(entry => entry?.restricted) ||
            Object.values(presets.substates).some(options => options.some(item => item.restricted));
          if (!publish) return;
          const substates = core.createSubstateCatalog({ name: manifest.name, profile, manifest: appearance,
            assets: Object.entries(appearance.composition.assets).map(([id, asset]) => ({ ...asset, id, source: asset.file })),
            composition: role.composition, fileExists: file => Object.values(appearance.composition.assets).some(asset => asset.file === file) });
          character = core.createCharacterState({ state: roles, composition: role.composition, substates, presets, nextId: platform.newId,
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
          publish?.({ kind: 'activity', payload: { active: !suspended } });
        },
        save() { dirty = true; },
      };
    } });
    const ready = await runtime.ready;
    if (ready.phase !== 'ready') throw Error(`${manifest.name} 启动失败：${startupError?.message || ready.reasonCode}`);
    return view();
  }

  function chatAppearance(input) {
    if (tryingOn || wardrobe.view().draft || roles.sleeping(state)) return null;
    appearanceSession.sync(state.settings, presets);
    const context = appearanceSession.context(presets);
    if (!context.automatic || core.otherTarget(input.text, context)) return null;
    const choices = wardrobeCatalog.build('outfit', state.settings, state.settings, context.pose, presets);
    const enabled = new Set(choices.filter(card => card.enabled).map(card => card.id));
    context.candidates = Object.fromEntries(Object.entries(context.candidates).filter(([id, poses]) =>
      enabled.has('outfit:' + id) && Object.keys(poses).length));
    context.wardrobeOutfits = Object.fromEntries(Object.keys(context.candidates).map(id => [id, context.outfitNames[id]]));
    context.substateCandidates = context.substateCandidates.filter(row => row.automatic && enabled.has('substate:' + row.id));
    const selection = core.wardrobeRequest({ text: input.text, currentInput: input, appearanceContext: context });
    if (selection && selection.kind !== 'outfit') return null;
    const requested = selection ? core.wardrobeAction(selection.outfit) : core.request(input.text, context)?.action;
    if (!requested && !/换|穿|脱|披|坐|站|起身|转身|转过|回头|姿势|姿态|背对|面向|拉链|搭配|衣服|衣装/.test(input.text)) return null;
    const options = Object.entries(context.candidates).map(([id, poses]) => ({ id, name: context.outfitNames[id], poses: Object.keys(poses) }));
    const format = model.protocol && model.protocol !== 'chat'
      ? '接受时设 intent="accept"，appearance 示例 [{"outfit":"服装ID","pose":"姿态ID","substate":""}]，substate 只可单独变化。拒绝、假设、引用、回忆或目标不可用时填 []'
      : '接受时 HEAD 设 intent="accept"，appearance 填目标对象，例如 {"outfit":"服装ID","pose":"姿态ID"}，只填写变化字段，或单独填 {"substate":"当前搭配细节ID"}。拒绝、假设、引用、回忆或目标不可用时填 null';
    const instruction = '本轮仅按用户对当前角色的明确请求改变外观。' + format + '，保持画面，台词与实际变化一致。以下是可用搭配资料：' +
      JSON.stringify({ options, poses: context.poseNames, details: context.substateCandidates.map(({ id, name }) => ({ id, name })),
        requested: requested && { outfit: requested.outfit, pose: requested.pose, substate: requested.substate } });
    return { context, requested, instruction };
  }

  function prepareAppearance(head, choice, input) {
    if (!choice || head?.intent !== 'accept') return null;
    const { context, requested } = choice;
    const target = head.appearance ?? requested;
    if (!target || typeof target !== 'object' || Array.isArray(target) || target.basis === 'noncurrent' || target.steps ||
        target.meaning && (target.meaning.actor !== 'character' || !['action', 'request'].includes(target.meaning.mode))) return null;
    const { outfit, pose, substate } = target;
    if (![outfit, pose, substate].some(Boolean) || [outfit, pose, substate].some(value => value !== undefined && typeof value !== 'string')) return null;
    if (requested?.outfit && requested.outfit !== outfit || requested?.pose && requested.pose !== pose ||
        requested?.substate && requested.substate !== substate) return null;
    if (substate) {
      if (outfit || pose || !context.substateCandidates.some(row => row.id === substate)) return null;
    } else {
      if (!Object.hasOwn(context.candidates, outfit ?? context.outfit)) return null;
      const poses = context.candidates[outfit ?? context.outfit];
      if (!poses || !Object.hasOwn(poses, pose ?? context.pose)) return null;
    }
    const action = { signal: 'neutral', basis: 'instruction', outfit, pose, substate,
      meaning: { actor: 'character', mode: 'request', operation: 'change' } };
    if (!core.request(input.text, context, { appearance: action })) return null;
    const plan = appearanceSession.prepareTurn(scope.platform.newId(), action, appearanceSession.versions,
      presets, appearanceSession.epoch, '', input.text);
    if (plan?.events.length !== 1 || !appearanceSession.validatePlan(plan.events, presets)) return null;
    return plan.events[0];
  }

  function contextHistory(rows, storyKey, limit = 12) {
    return rows
      .filter(row => row.kind !== 'event' && !row.localMemory && !row.incomplete && (storyKey ? row.storyKey === storyKey : !row.storyKey))
      .slice(-limit)
      .map(row => ({ role: row.role, content: row.role === 'user' ? row.text.slice(0, 2000) : row.text }));
  }

  function updateArchive() {
    if (session.storyKey || session.memoryPolicy === 'isolated') return;
    archive.update(session.id, contextHistory(messages, null, core.contextLimits.archive));
    return archive.snapshot();
  }

  function finishMessage(row, remaining, continuation, textOnly, visible, speed) {
    unsent.stage(draftScope(), row.id, remaining);
    status = row.spokenText;
    playback = undefined;
    if (remaining.length) {
      playback = { rows: remaining, sessionId: session.id, previous: row.id, continuation, textOnly,
        speed, due: clock.wall + core.replyDelay(core.deliveryWait(remaining[0].delivery, core.imTiming.messageGapMs), speed, remaining[0].text) };
    } else if (continuation && !session.storyKey && session.memoryPolicy !== 'isolated') {
      care.planReply(careContext, session.id, continuation, visible);
    }
    storeSession();
  }

  function advanceMessage(params) {
    if (!playback || params.id !== playback.rows[0].id || clock.wall < playback.due) return view();
    if (session.id !== playback.sessionId || messages.at(-1)?.id !== playback.previous) {
      playback = undefined;
      return view();
    }
    const { rows, continuation, textOnly, speed } = playback;
    const [row, ...remaining] = rows;
    row.time = clock.wall;
    historyOffset = 0;
    messages = appendRows(session.id, messages, [row]);
    session = sessionRules.append(session, [row]);
    state.history = [...state.history, { role: 'assistant', content: row.text }].slice(-12);
    finishMessage(row, remaining, continuation, textOnly, params.visible === true, speed);
    return update({ animation: 'talk', text: row.spokenText, presentation: row.presentation }, textOnly);
  }

  function dailyReality(input, target, proactive = false) {
    if (!input || !target || target.storyKey || input.characterId !== manifest.characterId || input.sessionId !== target.id ||
        (proactive && input.care !== true)) return;
    return core.realityContext.prepare(input, clock.wall, companion.events);
  }

  function acceptMessage(params, signal) {
    if (activeReservation(session.id)) throw Error('另一台设备正在回复，请稍后发送');
    if (params.sessionId && params.sessionId !== session.id) throw Error('会话已切换');
    const choice = session.storyKey && story?.choices.find(item => item.key === session.storyKey);
    if (session.storyKey && !choice) throw Error('当前剧情节点不可用');
    const value = params.action ? {dialogue:params.text, action:params.action} : params.text;
    const row = core.outgoingMessage(value, scope.platform, 'pocket', choice && {storyKey:choice.key,storyLabel:choice.label});
    if (!choice && !row.action && session.memoryPolicy !== 'isolated' && core.memoryRuntime.memoryIntent(row.text)) row.localMemory = true;
    if (row.localMemory) unsent.clear();
    else unsent.accept(draftScope(), messages.at(-1)?.id, row.id);
    playback = undefined;
    historyOffset = 0;
    messages = appendRows(session.id, messages, [row]);
    session = sessionRules.append(session, [row]);
    if (!choice && !row.localMemory) state.history = [...state.history, { role:'user', content:row.text }].slice(-12);
    if (companion.proactiveConfig.messagingEnabled && careContext.proactiveSessionId() === session.id) care.noteUser(careContext);
    storeSession();
    // Finish journal commands before a rapid correction can supersede a model reply.
    if (row.localMemory) return chat(row.text, signal, true, false, undefined, row.id)
      .then(result => ({ ...result, acceptedId: row.id, localReply: true }));
    return { ...update(null,true), acceptedId:row.id, collectMs:core.collectDelay(params.replySpeed) };
  }

  function chat(text, signal, textOnly, visible, reality, acceptedId, speed) {
    const pending = acceptedId && core.pendingMessage(messages, acceptedId, session.storyKey);
    if (acceptedId && !pending) return view();
    if (pending) text = pending.input.structured ? pending.input : pending.input.text;
    if (activeReservation(session.id)) throw Error('另一台设备正在回复，请稍后发送');
    const request = core.admitDialogue(text, { name: manifest.name, busy: !!pendingTransport });
    if (request.error) return { ...view(), notice: request.error };
    let activeStory = null;
    if (session.storyKey) {
      const choice = story?.choices.find(item => item.key === session.storyKey);
      if (!choice) return { ...view(), notice: '当前剧情节点不可用，请重新选择故事进度或日常陪伴' };
      activeStory = {
        position: { storyKey: choice.key, storyLabel: choice.label },
        context: story.resolve(choice.id, request.input.text).context,
        history: contextHistory(messages, choice.key),
      };
    }
    playback = undefined;
    if (companion.proactiveConfig.messagingEnabled && careContext.proactiveSessionId() === session.id) care.noteUser(careContext);
    let presentation;
    let notice;
    return core.runDialogue(request.input, { channel: 'pocket', accepted:pending?.accepted, ...(activeStory ? { story: activeStory.position } : {}) }, {
      now: scope.platform.now, newId: scope.platform.newId, signal,
      current: () => !superseded && runtime.accepting(), sessions: () => ({
        active: () => session,
        append(id, rows) {
          if (id !== session.id) throw Error('pocket-invalid-session');
          historyOffset = 0;
          messages = appendRows(id, messages, rows);
          session = sessionRules.append(session, rows);
          dirty = true;
        },
      }),
      archive: updateArchive,
      prepareMemories: async query => recall(query),
      history: () => {
        const rows = activeStory ? activeStory.history : state.history;
        return pending && !pending.accepted.localMemory ? rows.slice(0,-1) : rows;
      }, pending(value) { draftReply = value?.draft || ''; },
      config: () => ({ model: model.enabled ? model.model : 'local-dialogue' }),
      localMemory(user, current) {
        if (activeStory) return;
        if (!core.memoryRuntime.memoryIntent(user.text)) return;
        const next = JSON.parse(JSON.stringify(companion));
        const last = messages.slice().reverse().find(row => row.role === 'user' && row.id !== user.id && !row.storyKey);
        const result = core.memoryRuntime.localCommand(next, user, current, memoryPorts(), last?.id);
        if (!result) return;
        return { message: result.message, commit() {
          if (!result.changed) return;
          Object.assign(companion, next);
          lastMemoryId = result.id;
        } };
      },
      async generate(request) {
        roles.advance(state);
        if (model.enabled) {
          const choice = textOnly ? null : chatAppearance(request.input);
          const streaming = model.streaming !== false;
          const source = session, connection = model;
          let contextChars;
          const dialogueConfig = activeStory ? {
            ...request.config,
            inlinePresentation: true, inlineAppearanceContext: choice?.context, frontendRouting: { streaming },
            prompt: model.prompt || '', storyContext: activeStory.context, memoryPolicy: 'isolated', memories: [],
            sessionSummary: '', worldbook: null, collectionWorldbook: null,
          } : {
            ...request.config, ...state.character, realityContext: dailyReality(reality, session),
            collectionWorldbook: collection, inlinePresentation: true, inlineAppearanceContext: choice?.context, frontendRouting: { streaming },
            prompt: model.prompt || '', worldbook: book, timelineOrder: session.timelineOrder, sessionSummary: session.summary,
            memoryPolicy: session.memoryPolicy,
            allowSearch: !!request.config.archive?.summary && !choice && !request.input.structured && model !== searchRejectedFor,
            memories: request.config.memories,
          };
          if (pending) dialogueConfig.unsentReply = unsent.take(draftScope(), acceptedId);
          dialogueConfig.provider = model.protocol || 'chat';
          dialogueConfig.inlineFormat = dialogueConfig.provider === 'chat' ? 'packet' : 'json';
          dialogueConfig.baseUrl = model.baseUrl;
          dialogueConfig.appearanceInstruction = choice?.instruction;
          const reply = await core.generateDialogue({ config: dialogueConfig,
            history: request.history, text: request.prepared.text, stats: state, structured: true,
            onDelta: request.onDelta, onResult: request.onResult }, {
            selectCollection: books.select, now: scope.platform.now, adapter: manifest.runtime.adapter, persona: persona ?? {
              roleInstruction: '', evidenceInstruction: '', responseInstruction: '',
            }, canon: role.canon, mood: role.mood, touchDialogue: role.touchDialogue,
            active: () => !signal.aborted && runtime.accepting(),
            current: () => runtime.accepting() && !signal.aborted && session === source && model === connection,
            searchMemory: companion.useMemories === false ? undefined : query => recall(query).map(row => row.text),
            async request(body, onDelta) {
              const stream = streaming && !body.tools;
              if (stream) body.stream = true;
              const response = await transport(body, signal, stream ? onDelta : null, {contextChars});
              if (response?.choices?.[0]?.finish_reason === 'length') throw Error('回复已达输出上限，请重新发送');
              return response;
            },
            decode(content, onFullText) {
              const format = core.inspectPacketFormat(content);
              if (format.hasMarker && !format.valid) {
                throw Error(core.packetViolationMessage(format.violation));
              }
              const decoded = decodeDialogue(content, { mood: role.mood, onFullText });
              if (!decoded.text.trim() || decoded.text.includes('<<<DESKET:') || content.startsWith(core.HEAD_START) && !decoded.head) {
                throw Error('模型回复格式无效，请重新发送');
              }
              return decoded;
            }, note(detail) {
              if (detail.contextChars) contextChars = detail.contextChars;
              if (detail.searchFallback) searchRejectedFor = connection;
            },
            text: { truncate: (value, limit) => value.slice(0, limit), MAX_TEXT: 2000, diagnostic: () => ({}), warning: '回复达到显示上限。' },
          });
          if (typeof reply === 'string') return { text: reply };
          const appearanceEvent = prepareAppearance(reply.head, choice, request.input);
          if (!textOnly && reply.head?.intent === 'accept' && reply.head.appearance && !appearanceEvent) notice = '当前搭配无法应用，已保留原来的外观。';
          return { text: reply.text, presentation: reply.presentation, dialoguePlan: reply.head?.plan, appearanceEvent, usage: reply.usage };
        }
        const line = roles.interact(state, 'hello');
        return { text: line.text, presentation: core.expression.segments(line.text) };
      },
      validatePresentation() {}, localPresentation: core.expression.segments,
      async beforeFirst(beat, assistants) {
        if (!pending) return true;
        const deliveryMs = core.replyDelay(core.deliveryWait(beat), speed, assistants[0].text, true);
        if (!deliveryMs) return true;
        unsent.stage(draftScope(), acceptedId, assistants);
        // Yield the native host a cancellable timer, never a provider request.
        return new Promise(resolve => {
          pendingTransport = { deliveryMs, resolve };
          wakeTransport?.();
        });
      },
      publish(_, assistant, history, event) {
        this.publishBatch(_, [assistant], history, event);
      },
      publishBatch(_, assistants, history, event) {
        const change = event.appearance;
        if (change && appearanceSession.commit(change.id, change.revision)) {
          state.settings = appearanceSession.settings;
          edgePose = '';
        }
        presentation = assistants[0]?.presentation;
        if (!activeStory) state.history = history ?? state.history;
        finishMessage(assistants[0], assistants.slice(1), event.continuation, textOnly, visible, speed);
        const committed = session;
        if (!activeStory) schedule(0, () => { if (runtime.accepting() && session === committed) updateArchive(); });
      },
      remember(user, assistant, _plan, extract) {
        if (!activeStory && onlineMemory() && extract) {
          companion.routes.memory.enabled = true;
          core.memoryRuntime.recordChat(companion, { ...user, origin: core.memoryRuntime.origin(session) }, recall(user.text).map(item => item.id), true, scope.platform.now);
        }
      },
    }).then(result => superseded ? view() : result.error ? { ...view(), notice: result.error } :
      { ...update({ animation: 'talk', text: status, presentation }, textOnly), notice });
  }

  function recall(query) {
    if (companion.useMemories === false) return [];
    const memories = core.memoryRecall.visible(companion.memories, session, clock.wall);
    return core.memoryRecall.legacyRetrieve({ memories }, query, core.memoryRecall.tokens);
  }

  function trimTranscript(rows) {
    let turns = 0, events = 0;
    return rows.slice().reverse().filter(row => row.kind === 'event' ? ++events <= 30 : ++turns <= transcriptLimit).reverse();
  }

  function followCurrentSession() {
    const binding = companion.proactive.activeSession;
    if (binding?.mode === 'manual' && sessions.has(binding.id)) return;
    if (binding?.mode === 'last-used' && binding.id === session.id) return;
    delete companion.proactive.pendingReply;
    companion.proactive.activeSession = { id: session.id, mode: 'last-used', updatedAt: scope.platform.now() };
    dirty = true;
  }

  function setupCare() {
    companion.proactiveConfig = core.proactiveConfig.config({ ...companion.proactiveConfig, channel: 'desktop' });
    companion.proactive = core.proactiveConfig.state(companion.proactive);
    followCurrentSession();
    care = core.proactive.createProactiveRuntime({ clock: scope.platform.now, createId: scope.platform.newId,
      resumeOverdue: true, createController: () => ({ signal: { aborted: false }, abort() { this.signal.aborted = true; } }),
      combineSignals: (...signals) => ({ get aborted() { return signals.some(signal => signal.aborted); } }) });
    const proactiveSessionId = () => {
      const binding = companion.proactive?.activeSession;
      return binding?.mode === 'manual' && binding.id && sessions.has(binding.id) ? binding.id : session.id;
    };
    const proactiveSession = () => sessions.get(proactiveSessionId())?.info || session;
    careContext = {
      store: { data: companion }, jobs: new Set(), pendingJobs: new Set(), proactiveService: () => care,
      change(apply) { apply(companion); dirty = true; },
      cancel() { careRequest?.reject(Error('用户正在操作')); },
      async job(name, run) {
        careContext.jobs.add(name);
        try { return await run(scope.signal); } finally { careContext.jobs.delete(name); }
      },
      proactiveModelReady: () => !!(model.enabled && model.model),
      proactiveSessionId,
      proactiveSessionAvailable: () => !!proactiveSessionId(),
      proactiveBlocked: () => roles.sleeping(state) || tryingOn ? '角色正在休息或试穿' : '',
      async proactiveGenerate(signal, config, sessionId, text = core.proactive.instruction) {
        const target = sessions.get(sessionId)?.info || proactiveSession();
        const targetRecord = sessions.get(target.id);
        const { query, history, extra } = core.backgroundContext(text, targetRecord?.history || state.history, true, config.maxOutputTokens);
        let fallback = false;
        const reply = await core.generateDialogue({ text, history, stats: state, maxTokens: config.maxOutputTokens,
          onResult(result) { fallback = result.status === 'fallback'; },
          config: { ...state.character, ...extra, collectionWorldbook: collection, model: model.model, prompt: model.prompt || '', worldbook: book,
            timelineOrder: target.timelineOrder, sessionSummary: target.summary,
            realityContext: dailyReality(careContext.reality, target, true),
            memories: companion.useMemories === false || target.memoryPolicy === 'isolated' ? [] : core.memoryRecall.legacyRetrieve({ memories: core.memoryRecall.visible(companion.memories, target, clock.wall) }, query, core.memoryRecall.tokens) } }, {
          now: scope.platform.now, adapter: manifest.runtime.adapter, persona, canon: role.canon, mood: role.mood,
          touchDialogue: role.touchDialogue, selectCollection: books.select, note() {},
          text: { truncate: (value, limit) => value.slice(0, limit), MAX_TEXT: 2000, diagnostic: () => ({}), warning: '' },
          request(body) {
            if (signal.aborted) throw Error('请求已取消');
            return new Promise((resolve, reject) => {
              const { id, expires } = companion.proactive.task;
              careRequest = { id, expires, resolve, reject, sessionId: target.id, revision: messageRevision(sessions.get(target.id)) };
              careReady({ id, body });
            });
          },
        });
        return fallback ? '' : reply;
      },
      deliverProactive({ id, text, sessionId, replyPlan }) {
        const target = sessions.get(sessionId || proactiveSessionId());
        if (!target) return { status: 'deferred' };
        const row = { id, text, role: 'assistant', channel: 'pocket', time: clock.wall, context: { source: 'proactive' },
          ...(replyPlan ? { turnId: scope.platform.newId(), sequence: 1, origin: 'follow-up' } : { kind: 'event' }) };
        target.messages = appendRows(target.info.id, target.messages, [row]);
        target.info = sessionRules.append(target.info, [row]);
        target.history = [...target.history, { role: 'assistant', content: text }].slice(-12);
        sessions.set(target.info.id, target);
        dirty = true;
        careDelivery = { ...row, sessionId: target.info.id };
        if (target.info.id === session.id) {
          messages = target.messages; session = target.info; state.history = target.history; historyOffset = 0; storeSession();
        }
        return { status: 'presented' };
      },
    };
  }

  async function cancelCare() {
    if (!careRequest) return;
    care.cancel(careContext, '状态已改变，已跳过');
    await careTick;
    careRequest = null;
  }

  async function prepareCare(params) {
    if (careRequest && careRequest.expires <= clock.wall) await cancelCare();
    if (careRequest || playback || !companion.proactiveConfig.messagingEnabled) return {};
    roles.advance(state);
    if (params.visible) care.markVisible(careContext, session.id);
    const { next, replyKind } = care.status(careContext);
    if (params.desktop && !replyKind && next > 0 && clock.wall >= next) {
      companion.proactive.next = clock.wall + 900000;
      companion.proactive.lastResult = '电脑正在负责主动关心，手机稍后再检查';
      dirty = true;
      return { state: view() };
    }
    careDelivery = null;
    const ready = new Promise(resolve => { careReady = resolve; });
    careContext.reality = params.reality;
    try {
      careTick = care.tick(careContext);
      const request = await Promise.race([ready, careTick.then(() => ({}))]);
      return { ...request, state: view() };
    } finally {
      careReady = null;
      delete careContext.reality;
    }
  }

  async function finishCare(params) {
    if (!careRequest || params.id !== careRequest.id) return view();
    if (params.cancel || careRequest.expires <= clock.wall || careRequest.sessionId !== careContext.proactiveSessionId() ||
        careRequest.revision !== messageRevision(sessions.get(careRequest.sessionId))) {
      await cancelCare();
      return view();
    }
    if (params.response) careRequest.resolve(params.response);
    else careRequest.reject(Error('模型连接失败'));
    await careTick;
    careRequest = null;
    if (!careDelivery) return view();
    const delivered = careDelivery;
    careDelivery = null;
    const visible = delivered.sessionId === session.id && !params.background;
    return { ...(visible ? update({ text: delivered.text, animation: 'talk' }) : view()),
      ...(visible || params.background ? { careMessage: delivered.text } : {}),
      ...(delivered.origin === 'follow-up' ? { followupSent: true } : {}) };
  }

  function transport(body, signal, onDelta, diagnostics) {
    if (signal.aborted || pendingTransport) throw Error('模型请求已取消或正在进行');
    return new Promise((resolve, reject) => {
      pendingTransport = { body, resolve, reject, onDelta, diagnostics };
      wakeTransport?.();
    });
  }

  function selectedEntry(id) { return book.entries.find(entry => entry.id === id); }

  function messageRevision(record) {
    return record ? `${record.info.messageCount}:${record.messages.at(-1)?.id ?? ''}` : '';
  }

  function assist(method, params) {
    const { kind, sessionId, prefix, settings } = params;
    if (!model.enabled) throw Error('请先启用文字聊天模型');
    const record = sessions.get(sessionId);
    if (!record || (kind !== 'title' && sessionId !== session.id)) throw Error('会话已切换');
    const { info } = record;
    if (info.storyKey) throw Error('故事进度使用独立对话上下文');
    const revision = JSON.stringify([manifest.characterId, info.createdAt, messageRevision(record),
      ...(kind === 'title' ? [info.title, info.updatedAt] : [])]);
    if (method === 'assist.prepare') {
      if (kind === 'title') {
        const turns = record.messages.filter(row => row.kind !== 'event' && row.channel !== 'qq');
        const last = turns.at(-1);
        const recent = turns.reverse();
        const reply = recent.find(row => row.origin !== 'follow-up');
        const user = recent.find(row => row.role === 'user');
        if (reply?.role !== 'assistant' || last.incomplete || !user || user.incomplete || reply.turnId !== user.turnId) {
          throw Error('请等待一轮对话结束后再生成标题');
        }
      }
      const body = core.chatAssist.prepare({ kind, prefix, settings, prompts: params.prompts, model: model.model, name: manifest.name,
        identity: profile.identity, character: state.character, stats: state, appearance: state.settings,
        messages: record.messages.filter(row => !row.localMemory), summary: info.summary });
      return { body, revision };
    }
    if (method !== 'assist.finish' || revision !== params.revision) throw Error('会话已更新');
    const result = core.chatAssist.decode(kind, params.response, prefix);
    if (kind !== 'title') return result;
    return manage('session.update', { id: sessionId, patch: result });
  }

  function portableMessage(row) {
    const { id, role, time, text, turnId, sequence } = row;
    const base = { id, role, time, text };
    if (turnId === undefined && sequence === undefined) return base;
    if (typeof turnId !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(turnId) || !Number.isInteger(sequence) ||
        (role === 'user' ? sequence !== 0 : sequence < 1 || sequence > 4)) throw Error('对话轮次无效');
    const followup = role === 'assistant' && sequence === 1 && row.origin === 'follow-up';
    return { ...base, turnId, sequence, ...(followup ? { origin: 'follow-up' } : {}) };
  }

  function pairedMessages(rows) {
    const pairs = [];
    let user;
    let turn;
    for (const { id, role, text, time, turnId, origin } of rows) {
      if (origin === 'follow-up') continue;
      if (role === 'user') {
        user = { id, role, text, time };
        turn = turnId;
      } else if (user && turn === turnId) {
        pairs.push(user, { id, role, text, time });
        user = undefined;
      } else if (turn && turn === turnId) {
        pairs.at(-1).text += text;
      }
    }
    return pairs;
  }

  function validateMessageOrder(rows) {
    const turns = new Map();
    for (let i = 0; i < rows.length; i++) {
      const row = rows[i];
      if (!row) throw Error('对话缺少消息');
      if (!row.turnId) {
        const reply = rows[++i];
        if (row.role !== 'user' || reply?.role !== 'assistant' || reply.turnId) throw Error('电脑对话缺少完整的问答');
        continue;
      }
      const previous = turns.get(row.turnId);
      const expected = previous === undefined ? (row.origin === 'follow-up' ? 1 : 0) : previous + 1;
      if (row.sequence !== expected || (row.origin === 'follow-up' && previous !== undefined)) throw Error('对话消息顺序无效');
      turns.set(row.turnId, row.sequence);
    }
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
      const { title, createdAt, memoryPolicy, timelineId, timelineOrder } = record.info;
      const rows = record.messages.filter(row => row.kind !== 'event' && !row.localMemory).map(portableMessage);
      while (rows[0]?.role === 'assistant' && rows[0].origin !== 'follow-up') rows.shift();
      return { value: { revision, info: { id, title, createdAt, memoryPolicy,
        ...(timelineId && timelineId !== 'default' ? { timelineId } : {}),
        ...(timelineOrder != null ? { timelineOrder } : {}) }, rows } };
    }
    if (incoming?.expected !== revision) throw Error('手机对话刚刚更新，请稍后同步');
    const { info, ids, rows } = incoming;
    const options = { title: info?.title, memoryPolicy: info?.memoryPolicy, timelineId: info?.timelineId, timelineOrder: info?.timelineOrder };
    if (info?.id !== id || typeof info.title !== 'string' || !Number.isSafeInteger(info.createdAt) ||
        !core.isSessionUpdateInput({ id, patch: options }) ||
        !Array.isArray(ids) || !ids.length || ids.length > transcriptLimit || new Set(ids).size !== ids.length ||
        !Array.isArray(rows) || rows.length > ids.length) throw Error('电脑会话格式无效');
    const previous = record?.messages ?? [];
    const known = new Map(previous.map(row => [row.id, row]));
    const added = [];
    for (const row of rows) {
      if (typeof row?.id !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(row.id) || !ids.includes(row.id) ||
          !['user', 'assistant'].includes(row.role) || typeof row.text !== 'string' || !row.text.trim() ||
          row.text.length > 12000 || !Number.isSafeInteger(row.time) || row.time < 0) throw Error('电脑消息格式无效');
      const old = known.get(row.id);
      if (old) {
        if (old.text !== row.text || old.role !== row.role || old.time !== row.time) throw Error('同一条消息内容不同，已保留手机记录');
      } else {
        known.set(row.id, { ...portableMessage(row), channel: 'desktop' });
        added.push(known.get(row.id));
      }
    }
    const ordered = ids.map(key => known.get(key));
    validateMessageOrder(ordered);
    const retained = [...previous.filter(row => row.kind !== 'event' && !ids.includes(row.id)), ...ordered].slice(-transcriptLimit);
    for (const event of previous.filter(row => row.kind === 'event')) {
      const index = retained.findIndex(row => row.time > event.time && row.role === 'user');
      retained.splice(index < 0 ? retained.length : index, 0, event);
    }
    if (id === careContext.proactiveSessionId() && added.length) care.noteSyncedUser(careContext, added);
    const base = record?.info ?? { ...sessionRules.create(sessions.size, options),
      id, createdAt: info.createdAt };
    const next = sessionRules.append(base, retained);
    next.messageCount = base.messageCount + added.length;
    next.updatedAt = Math.max(record?.info.updatedAt ?? 0, ...retained.map(row => row.time));
    const history = retained.filter(row => !row.localMemory).slice(-12).map(row => ({ role: row.role, content: row.role === 'user' ? row.text.slice(0, 2000) : row.text }));
    const merged = { info: next, messages: retained, history };
    changes?.merge(id, added);
    sessions.set(id, merged);
    if (id === session.id) { historyOffset = 0; setSession(merged); }
    dirty = true;
    return view();
  }

  function profileSync(method, kind, incoming) {
    const { portable, restore } = core.portableProfile;
    storeSession();
    if (method === 'sync.read') {
      const source = kind === 'care' ? state : kind === 'wardrobe' ? state.settings : kind === 'summaries'
        ? { rows: [...sessions.values()].map(record => record.info).filter(info => info.summary) } : { rows: companion[kind], deletedIds: companion.deletedIds };
      return { value: portable(kind, source) };
    }
    const value = portable(kind, incoming);
    if (kind === 'care') {
      Object.assign(state, core.portableProfile.carePatch(value, clock.wall, state.settings));
      roles.advance(state, clock.wall, true);
    }
    else if (kind === 'wardrobe') {
      if (tryingOn) throw Error('请先完成试穿');
      const next = roles.validateSettings({ ...state.settings, ...value }, roles.defaultSettings());
      if (JSON.stringify(portable(kind, next)) !== JSON.stringify(value)) throw Error('搭配与本机素材或授权不匹配');
      state.settings = next;
      appearanceSession.sync(next, presets);
    } else if (kind === 'summaries') {
      const rows = new Map(value.rows.map(item => [item.id, item.summary]));
      if (value.rows.some(item => !sessions.has(item.id))) throw Error('请先同步对应的对话记录');
      for (const record of sessions.values()) record.info.summary = rows.get(record.info.id) ?? '';
    } else {
      restore(kind, value, companion, hashText);
      if (kind === 'memories') lastMemoryId = undefined;
    }
    return update();
  }

  // Both native listeners authenticate the caller and pass only the explicitly shared categories.
  const revisions = new Map();
  const reservations = new Map();
  function activeReservation(id) {
    const current = reservations.get(id);
    if (current?.until > clock.wall) return current;
    reservations.delete(id);
  }

  function servePeer({ route, owner, body }) {
    const { scope: target, op, id, turnId } = body;
    if (!owner || !target || target.characterId !== manifest.characterId || target.version !== manifest.packageVersion) {
      throw Error('请在两台设备打开同版本角色');
    }
    if (route === 'messages' && target.kind === 'messages') {
      if (op === 'care') return { peerResponse: { handled: false } };
      if (op === 'index') return { peerResponse: messageSync('sync.read', {}).value };
      if (typeof id !== 'string' || !/^[a-zA-Z0-9_-]{1,64}$/.test(id)) throw Error('会话标识无效');
      const held = activeReservation(id);
      const owns = held && held.owner === owner && held.turnId === turnId;
      if (op === 'release') {
        if (owns) reservations.delete(id);
        return { peerResponse: { released: !!owns } };
      }
      const sessionTarget = { sessionId: id };
      const current = messageSync('sync.read', sessionTarget).value;
      const { revision, info } = current;
      const rows = op === 'read' && !body.multiReply ? pairedMessages(current.rows) : current.rows;
      if (revision !== body.revision) throw Error('对话刚刚更新，请先同步');
      if (op === 'read') {
        const { offset = 0, known } = body;
        if (!Array.isArray(known) || known.length > 500 || !Number.isInteger(offset) || offset < 0 || offset > rows.length) throw Error('分页无效');
        const skip = new Set(known);
        const page = [];
        let next = offset, size = 0;
        for (; next < rows.length; next++) {
          const row = rows[next];
          if (skip.has(row.id)) continue;
          size += bytes(JSON.stringify(row));
          if (size > 1024 * 1024) break;
          page.push(row);
        }
        return { peerResponse: { revision, info, ids: rows.map(row => row.id), rows: page, next: next < rows.length ? next : null } };
      }
      if (held && !owns) throw Error('另一台设备正在回复，请稍后发送');
      if (op === 'reserve') {
        if (typeof turnId !== 'string' || !/^[a-zA-Z0-9_-]{16,64}$/.test(turnId)) throw Error('轮次标识无效');
        for (const key of reservations.keys()) if (activeReservation(key)?.owner === owner && key !== id) throw Error('请先完成当前回复');
        const until = clock.wall + 180000;
        reservations.set(id, { owner, turnId, until });
        return { peerResponse: { turnId, until } };
      }
      if (op !== 'append' || (turnId != null && !owns) || !Array.isArray(body.rows) || !body.rows.length ||
          body.rows.length > 20) throw Error('请重新同步完整问答');
      const ids = body.rows.map(row => row.id);
      if (new Set(ids).size !== ids.length) throw Error('消息标识重复');
      const known = new Map(rows.map(row => [row.id, row]));
      for (const row of body.rows) {
        const existing = known.get(row.id);
        if (existing && (row.role !== existing.role || row.text !== existing.text || row.time !== existing.time)) throw Error('同一消息内容不同');
      }
      for (let i = 0; i < ids.length; i++) {
        if (body.rows[i].turnId) continue;
        if (body.rows[i].role !== 'user' || body.rows[i + 1]?.role !== 'assistant' || body.rows[i + 1].turnId) throw Error('请重新同步完整问答');
        if (known.has(ids[i]) !== known.has(ids[i + 1])) throw Error('问答部分重叠');
        i++;
      }
      const added = body.rows.filter(row => !known.has(row.id));
      let result = {};
      if (added.length) {
        const window = [...rows, ...added].slice(-transcriptLimit);
        while (window[0]?.role === 'assistant' && window[0].origin !== 'follow-up') window.shift();
        const ordered = window.map(row => row.id);
        result = messageSync('sync.apply', sessionTarget, { info: info ?? body.info, rows: added, ids: ordered, expected: revision });
      }
      if (owns) reservations.delete(id);
      return { ...result, peerResponse: { revision: messageRevision(sessions.get(id)), added: added.length } };
    }
    if (route === 'care' && target.kind === 'care') {
      if (!actions.has(body.action) || typeof body.actionId !== 'string' || !/^[a-zA-Z0-9_-]{16,64}$/.test(body.actionId)) throw Error('养成动作无效');
      const previous = servePeer({ route: 'read', body: { scope: target }, owner });
      if (previous.peerResponse.revision !== body.revision || state.careAnchor?.actionId === body.actionId) return previous;
      const before = state.careAnchor;
      const result = roles.interact(state, body.action);
      if (state.careAnchor === before) return previous;
      state.careAnchor.actionId = body.actionId;
      return { ...update(result), ...servePeer({ route: 'read', body: { scope: target }, owner }) };
    }
    if (!['read', 'revision', 'apply'].includes(route) || target.kind === 'messages') throw Error('同步操作无效');
    const value = manage('sync.read', { scope: target }).value;
    const snapshot = JSON.stringify(value);
    let previous = revisions.get(target.kind);
    if (!previous || previous.snapshot !== snapshot) {
      previous = { revision: scope.platform.newId(), snapshot };
      revisions.set(target.kind, previous);
    }
    const { revision } = previous;
    if (route === 'apply') {
      if (revision !== body.revision) throw Error('本机资料已变化，请重新同步');
      const result = manage('sync.apply', { scope: target, value: body.value });
      return { ...result, peerResponse: { state: 'applied' } };
    }
    if (body.knownRevision === revision) return { peerResponse: { revision, unchanged: true } };
    return { peerResponse: route === 'read' ? { value, revision } : { revision } };
  }

  function backup(method, params) {
    if (!changes || tryingOn || playback || careRequest) throw Error('请先结束当前操作');
    const { roleBackup, portable, restore, carePatch, backupLimits } = core.portableProfile;
    if (method === 'backup.export') {
      const profile = { preferences: state.character, worldbook: book, memories: {rows: companion.memories, deletedIds: companion.deletedIds},
        events: {rows: companion.events}, wardrobe: state.settings, care: state };
      const value = roleBackup({format:'desket.role', version:1, createdAt:clock.wall, characterId:manifest.characterId,
        packageVersion:manifest.packageVersion, activeSessionId:session.id, sessions:params.records, profile}, manifest);
      const file = JSON.stringify(value);
      if (bytes(file) > backupLimits.bytes) throw Error('角色备份超过大小限制');
      return {file};
    }
    if (method === 'backup.committed') {
      if (publish) publish({ kind: 'state', payload: scene() });
      return view();
    }
    if (typeof params.file !== 'string' || bytes(params.file) > backupLimits.bytes) throw Error('角色备份超过大小限制');
    let raw;
    try { raw = JSON.parse(params.file); } catch { throw Error('角色备份格式无效'); }
    const value = roleBackup(raw, manifest);
    const { profile } = value;
    const settings = roles.validateSettings({...state.settings, ...profile.wardrobe}, roles.defaultSettings());
    if (JSON.stringify(portable('wardrobe', settings)) !== JSON.stringify(profile.wardrobe)) throw Error('搭配与本机素材或授权不匹配');
    const next = {...state, ...carePatch(profile.care, clock.wall, settings), character: profile.preferences};
    next.settings = {...settings, ...(profile.care.careMode ? { careMode:profile.care.careMode } : {})};
    roles.advance(next, clock.wall, true);
    const journal = JSON.parse(JSON.stringify(companion));
    restore('memories', profile.memories, journal, hashText);
    restore('events', profile.events, journal, hashText);
    journal.pending = [];
    delete journal.proactive.pendingReply;
    journal.proactive.activeSession = {id:value.activeSessionId, mode:'last-used', updatedAt:clock.wall};
    const entries = value.sessions.map(({info, messages}) => ({info, additions:messages, history:contextHistory(messages, info.storyKey)}));
    next.history = entries.find(entry=>entry.info.id===value.activeSessionId).history;
    stagedRestore = {storage:'sqlite-v1', revision:clock.revision, replace:true, version:2, characterId:manifest.characterId,
      activeSessionId:value.activeSessionId, sessions:entries, companion:journal, state:next, book:profile.worldbook};
    dirty = true;
    return {staged:true};
  }

  // Apply the staged replacement only after the native transaction acknowledges its revision.
  function confirmRestore(revision) {
    const saved = stagedRestore;
    stagedRestore = undefined;
    if (!saved || revision !== saved.revision + 1) return;
    Object.assign(companion, saved.companion);
    Object.assign(state, saved.state);
    book = saved.book;
    sessions = new Map(saved.sessions.map(({info, additions, history}) => [info.id, {info, messages:trimTranscript(additions), history}]));
    historyOffset = 0; historyPage = undefined; lastMemoryId = undefined;
    unsent.clear(); reservations.clear(); revisions.clear();
    setSession(sessions.get(saved.activeSessionId));
    appearanceSession.sync(state.settings, presets);
    care.reschedule(careContext);
  }

  function manage(method, params, signal) {
    if (['backup.export', 'backup.restore', 'backup.committed'].includes(method)) return backup(method, params);
    if (method === 'sync.peer') return servePeer(params);
    if (method === 'sync.read' || method === 'sync.apply') {
      const target = params.scope;
      if (target?.characterId !== manifest.characterId || target.version !== manifest.packageVersion) throw Error('请先启动同步目标角色及对应版本');
      if (core.portableProfile.kinds.includes(target.kind)) return profileSync(method, target.kind, params.value);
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
      case 'proactive.save': {
        companion.proactiveConfig = core.proactiveConfig.config({ ...params, channel: 'desktop' }, companion.proactiveConfig);
        care.reschedule(careContext);
        dirty = true;
        return { ...view(), notice: '已保存主动消息设置' };
      }
      case 'session.import': {
        if (!changes) throw Error('请更新客户端后导入');
        let document;
        try { document = JSON.parse(params.file); } catch { throw Error('聊天记录格式无效'); }
        const chats = core.restoreChats(document, manifest.characterId, sessions.size, scope.platform);
        for (const { info, messages: rows } of chats) {
          changes.append(info.id, rows);
          sessions.set(info.id, { info, messages: trimTranscript(rows), history: contextHistory(rows, null) });
        }
        break;
      }
      case 'session.create': {
        const info = sessionRules.create(sessions.size, params);
        setSession({ info, messages: [], history: [] });
        followCurrentSession();
        storeSession();
        break;
      }
      case 'session.select': {
        const value = sessions.get(params.id);
        if (!value) throw Error('会话不存在');
        setSession(value);
        followCurrentSession();
        care.markVisible(careContext, session.id);
        break;
      }
      case 'session.active': {
        if (!['last-used', 'manual'].includes(params.mode)) throw Error('会话设置无效');
        const id = params.mode === 'last-used' ? session.id : params.id;
        if (!sessions.has(id)) throw Error('会话不存在');
        if (companion.proactive.activeSession?.id !== id) delete companion.proactive.pendingReply;
        companion.proactive.activeSession = { id, mode: params.mode, updatedAt: scope.platform.now() };
        dirty = true;
        break;
      }
      case 'session.update': {
        const record = sessions.get(params.id);
        if (!record || !core.isSessionUpdateInput({ id: params.id, patch: params.patch })) throw Error('会话设置无效');
        if (params.patch.memoryPolicy) care.discardReply(careContext, params.id);
        if (params.patch.memoryPolicy === 'isolated') discardSession(params.id, false);
        record.info = sessionRules.update(record.info, params.patch);
        if (session.id === params.id) setSession(record);
        break;
      }
      case 'session.story': {
        const record = sessions.get(params.id);
        if (!record) throw Error('会话不存在');
        const key = params.key == null || params.key === '' ? null : String(params.key);
        if (key !== null && !story?.choices.some(item => item.key === key)) throw Error('剧情节点无效');
        care.discardReply(careContext, params.id);
        record.info = sessionRules.update(record.info, { storyKey: key });
        if (session.id === params.id) setSession(record);
        break;
      }
      case 'session.history': {
        if (!Number.isSafeInteger(params.offset) || params.offset < 0 || (changes ? params.offset > 0 && (params.sessionId !== session.id || !Array.isArray(params.page) || !params.page.length || params.page.length > visibleLimit)
          : params.offset >= Math.max(1, messages.length))) throw Error('消息位置已改变');
        historyOffset = params.offset;
        historyPage = params.page;
        return view();
      }
      case 'session.delete': {
        if (sessions.size <= 1 || !sessions.has(params.id)) throw Error('请保留至少一个会话');
        discardSession(params.id, params.forget === true);
        sessions.delete(params.id);
        if (session.id === params.id) setSession(sessions.values().next().value);
        followCurrentSession();
        break;
      }
      case 'character.preferences': {
        const previous = state.character;
        state.character = roles.normalize({ ...state, character: { ...previous, ...params } }).character;
        break;
      }
      case 'memory.list':
        journalQuery = String(params.query ?? '').slice(0, 2000);
        journalPage = params.page ?? 0;
        journalSection = String(params.section ?? '');
        return view();
      case 'group.remember': {
        if (params.characterId !== manifest.characterId || !params.source || !params.text?.trim() || params.text.length > 600) throw Error('请核对记忆内容和目标角色');
        const previous = companion.memories.find(item => item.sources.includes(params.source));
        if (previous && previous.text !== params.text) throw Error('该次互动已有确认的记忆');
        if (!previous && !core.companionStore.putMemory(companion, { text: params.text, pinned: true, importance: 50,
          kind: 'experience', explicit: true, topics: ['共同互动'], sources: [params.source] }, memoryPorts(), clock.wall)) throw Error('记忆已遗忘或达到容量上限');
        break;
      }
      case 'memory.add': {
        if (typeof params.text !== 'string' || params.text.length > 600 || !params.text.trim()) throw Error('记忆正文须为 1–600 字');
        const next = JSON.parse(JSON.stringify(companion));
        core.companionStore.putMemory(next, { text: params.text, explicit: true, sources: ['manual'],
          pinned: params.pinned === true, importance: 50 }, memoryPorts(), clock.wall);
        Object.assign(companion, next);
        lastMemoryId = undefined;
        journalQuery = journalSection = '';
        journalPage = 0;
        break;
      }
      case 'memory.undo':
        if (!params.id || params.id !== memoryView().memorySettings.change?.id) throw Error('记忆已更新，请在角色手记中查看');
        core.companionStore.forget(companion, params.id, memoryPorts(), true);
        lastMemoryId = undefined;
        break;
      case 'memory.delete': core.companionStore.forget(companion, params.id, memoryPorts()); break;
      case 'memory.update': {
        if (!params.id) throw Error('请选择记忆');
        const next = JSON.parse(JSON.stringify(companion));
        return core.memoryRuntime.memoryCommand({ store: { data: next }, cancel() {}, view,
          change(apply) {
            apply(next);
            if (bytes(JSON.stringify(next.memories)) > 4 * 1024 * 1024) throw Error('记忆容量已满');
            Object.assign(companion, next);
            if (lastMemoryId === params.id) lastMemoryId = undefined;
            dirty = true;
          } }, 'memory:save', params, { assert() {}, memory: memoryPorts(), now: scope.platform.now });
      }
      case 'memory.settings':
        core.memoryRuntime.settings(companion, params, memoryTarget());
        if (params.notices === false) lastMemoryId = undefined;
        break;
      case 'memory.extract': return extractMemories(signal);
      case 'memory.remember': {
        if (session.memoryPolicy === 'isolated') throw Error('独立会话已暂停记忆');
        const source = (historyOffset && historyPage ? historyPage : messages).find(row => row.id === params.sourceId && row.role === 'user');
        if (!source || session.id !== params.sessionId) throw Error('请在当前会话选择自己的消息');
        if (source.storyKey) throw Error('故事进度对话独立运行，不记入日常长期记忆');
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
    if (!onlineMemory()) throw Error('请先开启在线聊天并在角色手记中允许在线整理');
    const target = memoryTarget();
    const currentSession = session.id;
    let changes = [];
    const config = { model: model.memoryModel };
    await core.memoryRuntime.extractMemory({ enabled: true, busy: false, config,
      rows() {
        const rows = core.memoryRuntime.extractionRows(companion, explicit?.text, explicit?.id, scope.platform.newId, scope.platform.now);
        if (explicit) rows[0].origin = core.memoryRuntime.origin(session);
        return rows;
      },
      request: async (route, rows) => {
        const response = await transport(core.modelRoutes.memoryBody(route, rows, core.importantEvents.day(clock.wall)), signal);
        const isValid = (name, value) => name === 'memoryEnvelope' ? Array.isArray(value?.memories) && value.memories.length <= 40 :
          typeof value?.text === 'string' && value.text.length <= 600 && typeof value.quote === 'string' && value.quote.length <= 2000 &&
          typeof value.sourceId === 'string' && (value.topics === undefined || Array.isArray(value.topics)) &&
          (value.importance === undefined || Number.isFinite(value.importance));
        return core.modelRoutes.memoryCandidates(core.modelRoutes.memoryEnvelope(response, isValid), rows, isValid);
      },
      live: () => !signal.aborted && onlineMemory() && target === memoryTarget() && session.id === currentSession, epoch: () => 0, clearedVersion: () => 0, cancelReason: () => '',
      apply(result, source) {
        const next = JSON.parse(JSON.stringify(companion));
        const previousIds = new Set(companion.memories.map(row => row.id));
        changes = core.memoryRuntime.applyExtraction(next, result, source, !!explicit, memoryPorts(), scope.platform.now,
          (event, memoryId, sourceId) => core.importantEvents.event({ ...event, memoryId, sourceId }, undefined, false, scope.platform.newId), true);
        // Core returns confirmed additions only. Review candidates also need a local journal notice.
        const candidate = next.memories.find(row => row.review && row.origin?.sessionId === currentSession && !previousIds.has(row.id));
        Object.assign(companion, next);
        if (candidate || changes.length) lastMemoryId = candidate?.id ?? changes[changes.length - 1];
        dirty = true;
      }, pause() { if (!explicit) { companion.memoryPaused = true; dirty = true; } }, sync() {},
    }).catch(error => { if (explicit) throw error; status = error.message; });
    return { ...view(), ...(explicit ? { notice: changes.length ? '已记入角色手记' : '已整理，暂无新增记忆' } : companion.memoryPaused ? { notice: status } : {}) };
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

  function groupMessages({ record, speaker, participantsContext, prompt = '', unsent }) {
    const query = [record.topic, ...record.lines.slice(-core.groupLimits.recent).map(item => item.text)].join('\n');
    function references(person) {
      const personal = person?.book ? core.worldbook.validate(person.book, person.characterId) : null;
      return person ? books.select(collectionSnapshot(person.collection), personal, query).text : '';
    }
    if (!participantsContext?.length) return core.groupPrompt(record, speaker, references(speaker), prompt);
    const speakers = participantsContext.map(person => core.groupSpeakerContext(record.participants, person, references(person)));
    return core.groupRoundPrompt(record, speakers, prompt, unsent);
  }

  async function dispatch(method, params) {
    if (method === 'group.merge') return core.mergeGroupRecords(params.local, params.record);
    if (method === 'group.delivery') {
      const plan = core.groupDelivery(params.record, params.content);
      for (const [index, beat] of plan.beats.entries()) {
        beat.delayMs = core.replyDelay(beat.delayMs, params.replySpeed, beat.text, index === 0);
      }
      return plan;
    }
    if (method === 'group.prompt') return { messages: groupMessages(params), collectMs: core.collectDelay(params.replySpeed) };
    if (method === 'runtime.start') return start(params);
    if (!runtime) throw Error('pocket-runtime-unavailable');
    if (!publish && (method.startsWith('wardrobe.') || ['presentation.resync', 'role.touch', 'overlay.edge'].includes(method))) {
      throw Error('请先启动陪伴');
    }
    if (['session.select', 'session.create', 'session.delete', 'session.story', 'session.update', 'runtime.close'].includes(method)) { playback = undefined; unsent.clear(); }
    if (careRequest && ['chat.accept', 'chat.send', 'runtime.close', 'model.settings', 'proactive.save', 'role.touch', 'role.action',
        'session.select', 'session.create', 'session.delete', 'session.active', 'session.update', 'session.story', 'sync.apply', 'character.privacy', 'wardrobe.open'].includes(method)) await cancelCare();
    if (method === 'runtime.activity') {
      await runtime.activity('background', !params.active);
      return params.active ? update() : view();
    }
    if (method === 'runtime.close') {
      await care.close();
      await runtime.close();
      return null;
    }
    if (method === 'model.settings') {
      model = params;
      reconcilePermission();
      dirty = true;
      return view();
    }
    if (method === 'proactive.due' && careRequest && careRequest.expires <= clock.wall) await cancelCare();
    return scope.enqueue(({ signal }) => {
      if (method.startsWith('assist.')) return assist(method, params);
      if (method.startsWith('wardrobe.')) return dress(method, params);
      switch (method) {
        case 'proactive.due': {
          roles.advance(state);
          const { next, reason } = care.status(careContext);
          return { due: !playback && !reason && next > 0 && clock.wall >= next };
        }
        case 'proactive.prepare': return prepareCare(params);
        case 'proactive.finish': return finishCare(params);
        case 'collection.reload':
          useCollection(params.group);
          return view();
        case 'runtime.save':
          dirty = true;
          return view();
        case 'role.refresh':
          roles.advance(state);
          return update();
        case 'character.privacy':
          if (params.characterId !== manifest.characterId) throw Error('当前角色已切换，请重新打开角色设置。');
          return changePrivacy(params.enabled);
        case 'overlay.edge': return overlayEdge(params.pose);
        case 'role.action':
          if (!actions.has(params.action)) throw Error('pocket-invalid-action');
          if (params.settled) {
            const patch = core.portableProfile.carePatch(params.settled, clock.wall, state.settings);
            const result = params.settled.actionId === params.actionId ? roles.interact(state, params.action) : null;
            Object.assign(state, patch);
            roles.advance(state, clock.wall, true);
            return update(result);
          }
          return update(roles.interact(state, params.action));
        case 'role.touch': {
          const requested = renderPose(state.settings, false);
          const selected = role.composition.poseSettings(presets, state.settings, requested) || state.settings;
          const pose = role.composition.resolve(appearance, selected, requested).pose;
          const part = role.interaction.partAt(params.x, params.y, { x: 0, y: 0, width: 1, height: 1 },
            appearance.composition.poses[pose].contentTop || 0, false, pose);
          return part ? update(roles.partInteract(state, part, clock.wall, pose)) : view();
        }
        case 'chat.accept': return acceptMessage(params, signal);
        case 'chat.advance': return advanceMessage(params);
        case 'chat.send':
          return chat(params.action ? { dialogue: params.text, action: params.action } : params.text, signal, !publish || params.textOnly === true, params.visible === true, params.reality, params.acceptedId, params.replySpeed);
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
  async function nextOutput() {
    const waiting = new Promise(resolve => {
      wakeTransport = () => resolve(JSON.stringify(pendingTransport.deliveryMs
        ? { deliveryMs: pendingTransport.deliveryMs }
        : { transport: pendingTransport.body, diagnostics: pendingTransport.diagnostics }));
      if (pendingTransport) wakeTransport();
    });
    try { return await Promise.race([inFlight, waiting]); }
    finally { wakeTransport = null; }
  }
  let wire;
  globalThis.PocketHost = Object.freeze({
    wire({method, input}) {
      if (method === 'encode') wire = DesketCore.modelCodec(input.protocol);
      const result = wire(method, input);
      if (method === 'finish' || method === 'decode' || result.invalid) wire = undefined;
      return JSON.stringify(result);
    },
    async receive(packet, time) {
      if (inFlight) throw Error('Core 请求正在进行');
      superseded = false;
      packets.length = 0;
      dirty = false;
      clock = time;
      changes?.acknowledge(time.revision);
      confirmRestore(time.revision);
      for (const [key, timer] of timers) if (timer.at <= clock.mono) {
        timers.delete(key);
        timer.invoke();
      }
      inFlight = host.receive(packet).then(() => JSON.stringify({ packets, ...(dirty ? { save: snapshot() } : {}) }))
        .finally(() => { inFlight = null; });
      return nextOutput();
    },
    transportDelta(delta, wall) {
      if (!pendingTransport?.onDelta || !inFlight) throw Error('流式请求已结束');
      clock.wall = wall;
      pendingTransport.onDelta(delta);
      const visible = draftReply.trimStart();
      return /^[{\[`]/.test(visible) || visible.includes('<') ? '' : visible.slice(0, 2000);
    },
    async transportResult(reply, wall) {
      if (!pendingTransport || !inFlight) throw Error('模型请求已结束');
      if (Number.isFinite(wall)) clock.wall = wall;
      const request = pendingTransport;
      pendingTransport = null;
      if (request.deliveryMs) {
        superseded = !!reply.superseded;
        if (reply.error) unsent.clear();
        request.resolve(!superseded && !reply.error);
      } else if (reply.superseded) { superseded = true; request.reject(Error('回复已更新')); }
      else if (reply.error) request.reject(Object.assign(Error(reply.error), {httpStatus:reply.httpStatus}));
      else request.resolve(reply.body);
      return nextOutput();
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
