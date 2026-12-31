'use strict';
// The Webcam page: a preview that never leaves, and the controls beside it in a few groups.

const TOOLS = [
  ['looks', 'wand-sparkles', 'Looks'],
  ['back', 'layers', 'Background'],
  ['light', 'sun', 'Light'],
  ['style', 'palette', 'Style'],
  ['frame', 'crop', 'Framing'],
  ['words', 'type', 'Name'],
  ['phone', 'smartphone', 'Camera'],
  ['sound', 'mic', 'Microphone'],
];
const MADE = {
  aurora: 'Northern lights',
  dusk: 'Dusk',
  grid: 'Neon grid',
  stars: 'Deep space',
  softbox: 'Studio wall',
  waves: 'Waves',
  city: 'City night',
  colours: 'Two colours',
  green: 'Green screen',
};
const STYLES = {
  none: 'None',
  film: 'Film',
  noir: 'Noir',
  neon: 'Neon',
  dream: 'Dream',
  hologram: 'Hologram',
  comic: 'Comic',
  heat: 'Heat',
  glitch: 'Glitch',
};
const EDGES = { none: 'None', glow: 'Glow', line: 'Line', sticker: 'Sticker' };
const AIR = { none: 'None', snow: 'Snow', embers: 'Embers', rain: 'Rain', bubbles: 'Bubbles' };
const FRAMES = { none: 'None', card: 'Rounded card', circle: 'Circle', neon: 'Neon', cinema: 'Cinema bars' };
const REACTIONS = [
  ['hearts', 'heart', 'Hearts'],
  ['confetti', 'party-popper', 'Confetti'],
  ['stars', 'star', 'Stars'],
  ['fireworks', 'rocket', 'Fireworks'],
];
const SCENES = [
  ['face', 'user', 'Face', 'Shows you'],
  ['desk', 'square', 'Desk', 'Shows your table'],
  ['away', 'coffee', 'Away', 'Hides you'],
];
const QUIET =
  'If this PC goes quiet after you installed a cable, Windows made the cable its speaker. Choose your ' +
  'own speakers again under the sound icon beside the clock.';

const Cam = {
  state: null,
  kind: 'looks',
  drawn: '',
  held: null,
  queue: {},
  timer: 0,
  zoomTo: null,
  zoomed: 0,
  wanted: 1,
  turn: 0,
  small: new Map(),
  trouble: '',
  wordsFor: '',
};
const book = () => Cam.state.book;
const lookOf = () => book().studio.look;

/** Reads or writes a value by a path like `studio.look.blur`. */
const read = path => path.split('.').reduce((o, k) => o?.[k], book());
function write(path, value) {
  const keys = path.split('.'),
    last = keys.pop();
  keys.reduce((o, k) => o[k], book())[last] = value;
}

/** Changes a setting here at once, and on its way to the engine a few times a second at most. */
function tweak(path, value) {
  write(path, value);
  Cam.queue[path] = value;
  if (!Cam.timer) Cam.timer = setTimeout(flush, 50);
}
function flush() {
  Cam.timer = 0;
  const patch = {};
  for (const [path, value] of Object.entries(Cam.queue)) {
    const keys = path.split('.'),
      last = keys.pop();
    keys.reduce((o, k) => (o[k] ??= {}), patch)[last] = value;
  }
  Cam.queue = {};
  run(call('cam:set', { patch }));
}

/** News from the engine. What is being changed right now stays as it is here. */
function camNews(state) {
  if (Cam.timer || Cam.held) {
    state.book = Cam.state?.book || state.book;
  }
  Cam.state = state;
  keepWords();
  if (page === 'cam') paintCam($('#page'));
}

// ---- pieces ----
const slider = (path, name, least = 0, most = 1) =>
  `<label class="line"><span>${name}</span><input type="range" min="${least}" max="${most}` +
  `" step="0.01" data-r="${path}" aria-label="${name}"><output data-o="${path}"></output></label>`;
const chips = (path, all) =>
  `<div class="chips" role="group">${Object.entries(all)
    .map(([k, n]) => `<button data-pick="${path}" data-v="${k}">${n}</button>`)
    .join('')}</div>`;
const toggle = (path, name, more = '') =>
  `<div class="tog"><div class="t">${name}${more ? `<small>${more}</small>` : ''}</div>` +
  `<button class="sw" role="switch" data-sw="${path}" aria-label="${name}"></button></div>`;
const part = (title, ...inside) =>
  `<section class="card part">${title ? `<h3>${title}</h3>` : ''}${inside.join('')}</section>`;
const shot = (id, name, pressed, remove) =>
  `<div class="cell"><button class="shot" data-look="${esc(id)}" aria-pressed="${pressed}">` +
  `<span class="im" data-small="${esc(id)}"></span><b>${esc(name)}</b></button>` +
  (remove
    ? `<button class="rm" data-rm="${esc(id)}" title="Delete this look" aria-label="Delete ${esc(name)}">` +
      `${I('x')}</button>`
    : '') +
  '</div>';

const PARTS = {
  looks() {
    const s = book().studio,
      own = s.saved;
    const mine = own.map(n => shot(n.id, n.name, s.from === n.id, true)).join('');
    return (
      '<div class="row" style="margin-bottom:12px">' +
      '<span class="dim sp">Tap one. Every part of it can be changed after.</span>' +
      `<button class="b" id="savelook">${I('save')}Save as mine</button></div>` +
      (mine
        ? '<h3 class="dim" style="margin-bottom:8px">Mine</h3><div class="shots" style="margin-bottom:16px">' +
          `${mine}</div>`
        : '') +
      '<div class="shots">' +
      Cam.state.looks
        .filter(n => !n.id.startsWith('mine-'))
        .map(n => shot(n.id, n.name, s.from === n.id))
        .join('') +
      '</div>'
    );
  },
  back() {
    const l = lookOf(),
      own = Cam.state.pictures;
    const kinds = { real: 'My room', blur: 'Blur', made: 'A scene', picture: 'My picture' };
    const scenes = Object.entries(MADE)
      .map(
        ([k, n]) =>
          `<button class="shot" data-made="${k}" aria-pressed="${l.made === k}">` +
          `<span class="im" data-small="made-${k}"></span><b>${n}</b></button>`,
      )
      .join('');
    const pictures = own
      .map(
        n =>
          `<div class="cell"><button class="shot" data-own="${n}" aria-pressed="${l.picture === n}">` +
          `<span class="im"><img alt="" src="/own/${n}"></span></button><button class="rm" data-rmown="${n}` +
          `" title="Delete this picture" aria-label="Delete this picture">${I('x')}</button></div>`,
      )
      .join('');
    return (
      part(
        '',
        chips('studio.look.backdrop', kinds),
        l.backdrop === 'blur' ? slider('studio.look.blur', 'How much') : '',
      ) +
      (l.backdrop === 'made'
        ? part(
            '',
            '<div class="two"><label>' +
              '<input type="color" data-c="studio.look.first" aria-label="First colour">First colour</label><label>' +
              '<input type="color" data-c="studio.look.second" aria-label="Second colour">Second ' +
              `colour</label></div><div class="shots">${scenes}</div>`,
          )
        : '') +
      (l.backdrop === 'picture'
        ? part(
            '',
            `<div class="shots"><button class="shot add" id="addpic">${I('plus')}Add a picture</button>` +
              `${pictures}</div>`,
          )
        : '') +
      part(
        'Edge around you',
        chips('studio.look.edge', EDGES),
        l.edge !== 'none' ? slider('studio.look.edge_size', 'Size') : '',
      )
    );
  },
  light: () =>
    part(
      '',
      toggle(
        'studio.evening',
        'Help in a dark room',
        'Takes out grain and lifts the picture a little. By day it does nothing. A lamp in front of you does far more.',
      ),
    ) +
    part('Lamp', slider('studio.look.lamp', 'Brightness'), slider('studio.look.side', 'Left or right', -1, 1)) +
    part(
      'Picture',
      slider('studio.look.exposure', 'Exposure', -1, 1),
      slider('studio.look.contrast', 'Contrast', -1, 1),
      slider('studio.look.colour', 'Colour', -1, 1),
      slider('studio.look.warmth', 'Warmth', -1, 1),
    ) +
    part('Detail', slider('studio.look.skin', 'Soft skin'), slider('studio.look.sharp', 'Sharpness')),
  style() {
    const l = lookOf();
    return (
      part(
        'Style',
        chips('studio.look.style', STYLES),
        l.style !== 'none' ? slider('studio.look.strength', 'Strength') : '',
      ) +
      part(
        'In the air',
        chips('studio.look.air', AIR),
        l.air !== 'none'
          ? slider('studio.look.air_size', 'How much') + toggle('studio.look.air_front', 'In front of you too')
          : '',
      ) +
      part('Frame', chips('studio.look.frame', FRAMES)) +
      part('Old film', slider('studio.look.corners', 'Dark corners'), slider('studio.look.grain', 'Grain')) +
      part(
        'Colours of glow, scenes and frames',
        '<div class="two"><label>' +
          '<input type="color" data-c="studio.look.first" aria-label="First colour">First</label><label>' +
          '<input type="color" data-c="studio.look.second" aria-label="Second colour">Second</label></div>',
      )
    );
  },
  frame: () =>
    part(
      'You',
      toggle(
        'studio.framing.follow',
        'Follow me',
        'Keeps your whole head in the picture while you move. Off, the picture stays put, and only moves ' +
          'after your head has been cut off for a moment.',
      ),
      slider('studio.framing.close', 'Closer'),
      slider('studio.framing.x', 'Left or right', -1, 1),
      slider('studio.framing.y', 'Up or down', -1, 1),
      toggle(
        'studio.framing.mirror',
        'Mirror for others',
        'Best left off. Meet, Zoom and Teams already flip your own view, and only yours: others see you the ' +
          'right way round.',
      ),
    ) +
    part(
      'Desk',
      toggle('tilt', 'Cut to the desk by tilting', 'Tip the phone so its camera looks down, and back again'),
      slider('studio.desk.close', 'Closer'),
      '<div class="tog"><div class="t">Turn the desk picture</div><button class="b" id="deskturn">' +
        `${I('rotate-cw')}Turn</button></div>`,
    ) +
    part('Break', toggle('cover', 'Cover the lens for a break', 'A hand over the camera shows the away card')),
  words() {
    const places = { false: 'Left', true: 'Right' };
    return (
      part(
        'Your name on the picture',
        toggle('studio.tag.on', 'Show it'),
        `<input class="field" data-w="studio.tag.name" placeholder="Your name" maxlength="40" aria-label="Your name">`,
        '<input class="field" data-w="studio.tag.line" placeholder="A line below it, for example what you ' +
          'do" maxlength="60" aria-label="A line below your name">',
        chips('studio.tag.style', { glass: 'Glass', solid: 'Solid', plain: 'Plain', neon: 'Neon' }),
        chips('studio.tag.right', places),
      ) +
      part(
        'While you are away',
        '<input class="field" data-w="studio.away" placeholder="Back in a moment" maxlength="60" ' +
          'aria-label="Words on the away card">',
      )
    );
  },
  sound() {
    const m = Cam.state.mic,
      chosen = m.outlets.find(o => o.id === m.to);
    const own =
      '<p class="dim">Your call can simply use this PC\'s own microphone. For that there is nothing to do here.</p>';
    const none = part(
      'The phone as microphone',
      own,
      '<p class="dim">To use the phone\'s microphone instead, Windows needs a virtual audio cable. That is ' +
        'a driver, so LinkWand never installs one by itself. If you want it, install one yourself, for ' +
        'example VB-CABLE by VB-Audio. Its maker asks for a donation at home, and for a licence at work. ' +
        'After you restart the PC it shows up here.</p>',
      `<p class="dim">${QUIET}</p>`,
    );
    const how = m.on
      ? ''
      : "<ol><li>Go live on the phone.</li><li>There, tap <b>Use this phone's microphone</b>.</li>" +
        `<li>In your call, choose <b>${esc(m.microphone)}</b> as the microphone.</li></ol>`;
    const list = [
      ...(chosen ? [] : ['<option value="">Choose one</option>']),
      ...m.outlets.map(o => `<option value="${esc(o.id)}"${o.id === m.to ? ' selected' : ''}>${esc(o.name)}</option>`),
    ].join('');
    const into = part(
      'Where the sound goes',
      `<select class="field" id="micto" aria-label="Where the sound goes">${list}</select>`,
      '<p class="dim small">' +
        (chosen && !chosen.cable
          ? "This doesn't look like a virtual cable. You will hear the phone there, and your call may not."
          : 'A virtual cable passes it on to your call. Any other output only plays it here.') +
        '</p>',
      chosen && chosen.cable ? `<p class="dim small">${QUIET}</p>` : '',
    );
    const now = m.on
      ? `<p class="dim">It's on. In your call, choose <b>${esc(m.microphone)}` +
        '</b> as the microphone. You can mute it here. Only the phone can switch it on again.</p>'
      : `${own}<p class="dim">To use the phone's microphone instead:</p>${how}`;
    return (chosen ? part('The phone as microphone', now) : none) + (m.outlets.length ? into : '');
  },
  phone() {
    const a = Cam.state.about,
      n = Cam.state.numbers;
    const quality = part(
      'Picture',
      chips('studio.lines', { 1080: 'Sharpest, 1080', 720: 'Lighter, 720' }),
      '<p class="dim small">720 asks less of the phone, the Wi-Fi and this PC. Most calls show no more than that.</p>',
    );
    const asks = part(
      '',
      toggle(
        'invite',
        'Tell me on the phone',
        'When a program here opens the camera, the phone offers to start it. It never starts by itself.',
      ),
    );
    if (!Cam.state.live)
      return (
        part('', `<p class="dim">Lens, zoom, light and focus show here once the phone's camera is on.</p>`) +
        quality +
        asks
      );
    const lenses = (a.lenses || [])
      .map(l => `<button data-lens="${esc(l.id)}" aria-pressed="${l.id === a.lens}">${esc(l.name)}</button>`)
      .join('');
    const z = Cam.state.zoom;
    const nearer = z.person
      ? 'Comes closer to you, wherever you are in the picture, until your head fills it.'
      : "The phone's lens comes closer to the middle of its picture.";
    const zoom =
      z.most > z.least + 0.05
        ? `<label class="line"><span>Zoom</span><input type="range" min="${z.least}" max="${z.most}` +
          '" step="0.01" id="zoom" aria-label="Zoom"><output id="zoomo"></output></label><p class="dim small">' +
          `${nearer}</p>`
        : '';
    const kept = a.focuses === false ? 'light and color' : 'light, color and focus';
    const hold =
      `<div class="tog"><div class="t">Hold the light${a.focuses === false ? '' : ' and focus'}` +
      `<small>Keeps ${kept} as they are now, so nothing gets brighter or darker by itself. To stay in the ` +
      'picture, use Follow me under Framing.</small></div>' +
      '<button class="sw" role="switch" id="hold" aria-label="Hold the light"></button></div>';
    return (
      part(
        'Lens',
        `<div class="chips" role="group">${lenses}</div>`,
        zoom,
        a.can_torch
          ? `<div class="row wrap"><button class="b" id="torch" aria-pressed="${!!a.torch}">${I('flashlight')}` +
              `${a.torch ? 'Light off' : 'Light on'}</button></div>`
          : '',
        hold,
      ) +
      quality +
      asks +
      part(
        'Right now',
        `<div class="nums"><span><b data-n="rate">${n.rate.toFixed(0)}</b> pictures a second</span><span>` +
          `<b data-n="delay">${n.delay.toFixed(0)}</b> ms on this PC</span><span><b data-n="megabits">` +
          `${n.megabits.toFixed(1)}</b> megabits a second</span>` +
          (a.delay ? '<span><b id="lensdelay"></b> ms from lens to screen</span>' : '') +
          `<span>${esc(Cam.state.card)}</span></div>`,
      )
    );
  },
};

// ---- the page ----
function camPage(m) {
  m.classList.add('wide');
  if (!Cam.state) {
    put(m, 'camwait', '<div class="empty card">One moment</div>');
    run(call('cam:state').then(camNews));
    return;
  }
  paintCam(m);
}

function paintCam(m) {
  const shell =
    '<div class="cam"><div class="stage"><div class="screen" id="screen">' +
    '<canvas id="camview" width="960" height="540" role="img" aria-label="What others see"></canvas>' +
    '<div class="pill l" id="who"></div><div class="pill r" id="eyes" hidden></div></div>' +
    '<div class="scenes" role="group" aria-label="What others see">' +
    SCENES.map(
      ([k, i, n, what]) => `<button data-scene="${k}">${I(i)}<span><b>${n}</b><small>${what}</small></span></button>`,
    ).join('') +
    '</div><div class="row wrap" id="scenerow"><p class="dim small sp" id="scenehint" role="status"></p>' +
    '<button class="b" id="otherlens" hidden></button></div><div class="bar2">' +
    '<span class="dim small sp">Reactions</span>' +
    REACTIONS.map(
      ([k, i, n]) => `<button class="b sq" data-react="${k}" title="${n}" aria-label="${n}">${I(i)}</button>`,
    ).join('') +
    '</div><div id="notes" class="col" style="gap:12px"></div></div><div><div id="firstcam"></div>' +
    '<div class="kinds" role="group" aria-label="What to change">' +
    TOOLS.map(([k, i, n]) => `<button data-kind="${k}">${I(i)}${n}</button>`).join('') +
    '</div><div id="group"></div></div></div>';
  put(m, 'cam', shell, () => {
    Cam.drawn = '';
    m.onclick = camClick;
    m.oninput = camInput;
    m.onchange = () => {
      Cam.held = null;
    };
    watchView();
  });
  drawGroup();
  drawNotes();
  syncCam();
}

/**
 * The group is built anew only when its shape changes, so nothing jumps under the pointer. What only changes a value
 * belongs into syncCam. While the pointer holds something here it isn't built at all: that would take it away from under
 * the hand, and a slider would let go. It's made up for on letting go.
 */
function drawGroup() {
  if (isHeld($('#group'))) return;
  const html = PARTS[Cam.kind](),
    g = $('#group');
  const shape = Cam.kind + html.replace(/aria-pressed="\w+"|value="[^"]*"|<b data-n.*?<\/b>/g, '');
  if (Cam.drawn === shape) return;
  const { id, dataset } = document.activeElement || {};
  const focus = !g.contains(document.activeElement)
    ? ''
    : id
      ? `#${id}`
      : dataset.w
        ? `[data-w="${dataset.w}"]`
        : dataset.r
          ? `[data-r="${dataset.r}"]`
          : '';
  g.innerHTML = html;
  Cam.drawn = shape;
  if (focus) $(focus, g)?.focus();
  g.querySelectorAll('[data-small]').forEach(x => x.append(smallOf(x.dataset.small)));
}

function syncCam() {
  const s = Cam.state,
    live = !!s.live;
  $('#screen').classList.toggle('live', live && s.flows);
  $('#who').innerHTML =
    '<i></i><span>' +
    (live
      ? s.flows
        ? `Live from ${esc(s.live)}`
        : s.resting
          ? 'Ready, nobody is looking'
          : 'Waiting for the picture'
      : s.watching.length
        ? 'Your camera is off'
        : 'Preview without a camera') +
    '</span>';
  $('#camview').style.visibility = s.problem ? 'hidden' : '';
  $('#scenehint').textContent = sceneHint(s);
  const other = otherLens(s),
    b = $('#otherlens');
  b.hidden = !other;
  if (other) {
    b.dataset.lens = other.id;
    b.textContent = other.offer;
  }
  $('#eyes').hidden = !s.watching.length;
  $('#eyes').textContent = s.watching.map(w => w.name).join(', ');
  document
    .querySelectorAll('.cam [data-kind]')
    .forEach(b => b.setAttribute('aria-pressed', b.dataset.kind === Cam.kind));
  document
    .querySelectorAll('.cam [data-scene]')
    .forEach(b => b.setAttribute('aria-pressed', b.dataset.scene === s.scene));
  document
    .querySelectorAll('.cam [data-pick]')
    .forEach(b => b.setAttribute('aria-pressed', String(read(b.dataset.pick)) === b.dataset.v));
  document.querySelectorAll('.cam [data-sw]').forEach(b => b.setAttribute('aria-checked', !!read(b.dataset.sw)));
  document
    .querySelectorAll('.cam [data-look]')
    .forEach(b => b.setAttribute('aria-pressed', b.dataset.look === book().studio.from));
  document
    .querySelectorAll('.cam [data-made]')
    .forEach(b => b.setAttribute('aria-pressed', b.dataset.made === lookOf().made));
  document
    .querySelectorAll('.cam [data-own]')
    .forEach(b => b.setAttribute('aria-pressed', b.dataset.own === lookOf().picture));
  document.querySelectorAll('.cam [data-r]').forEach(r => {
    if (Cam.held !== r) r.value = read(r.dataset.r);
  });
  document.querySelectorAll('.cam [data-o]').forEach(o => {
    o.textContent = Math.round(read(o.dataset.o) * 100);
  });
  document.querySelectorAll('.cam [data-c]').forEach(c => {
    if (Cam.held !== c) c.value = read(c.dataset.c);
  });
  const zoom = $('#zoom');
  if (zoom && Cam.held !== zoom) {
    // Right after a touch the hand knows better than what the PC still says.
    const at = Date.now() - Cam.zoomed > 600 ? s.zoom.at : Cam.wanted;
    zoom.value = at;
    $('#zoomo').textContent = `${at.toFixed(1)}x`;
  }
  $('#hold')?.setAttribute('aria-checked', !!s.about?.locked);
  if ($('#lensdelay')) $('#lensdelay').textContent = s.about?.delay;
  document.querySelectorAll('.cam [data-w]').forEach(w => {
    if (document.activeElement !== w) w.value = read(w.dataset.w);
  });
  document.querySelectorAll('.cam [data-n]').forEach(b => {
    b.textContent = s.numbers[b.dataset.n].toFixed(b.dataset.n === 'megabits' ? 1 : 0);
  });
}

/** What the scene of the moment means, and the way back from it. */
function sceneHint(s) {
  const { tilt, cover } = s.book;
  if (s.scene === 'desk')
    return (
      'Desk is for a phone that looks down at your table. Others see it plain and whole, so your look and ' +
      'Follow me are off. ' +
      (tilt ? 'Tip the phone back up, or press Face,' : 'Press Face') +
      ' to show yourself again.'
    );
  if (s.scene === 'face')
    return tilt && cover
      ? 'Tip the phone down for your desk, or put a hand over its lens for a break.'
      : tilt
        ? 'Tip the phone down for your desk.'
        : cover
          ? "Put a hand over the phone's lens for a break."
          : 'Others see you, with your look.';
  if (s.chosen)
    return (
      "You're hidden behind your away card until you press Face or Desk. If its words look backwards in " +
      'your call, that is only your own view there. Others read them properly.'
    );
  if (s.covered) return "You're hidden while the lens is covered. Take your hand away to come back.";
  return s.live
    ? "Others see your away card until the phone's picture arrives."
    : 'Your camera is off, so others see your away card.';
}

/** The back camera is the sharper one for a table, and after the table comes the camera from before. */
function otherLens(s) {
  const all = s.about?.lenses || [],
    back = all.find(l => l.name === 'Back');
  if (!s.live) Cam.face = '';
  if (s.scene === 'desk' && s.about?.front && back) return { ...back, offer: 'Use the back camera' };
  const before = s.scene === 'face' && Cam.face && s.about?.lens !== Cam.face && all.find(l => l.id === Cam.face);
  return before && { ...before, offer: 'Use the front camera again' };
}

/** What still has to be done, and how the camera reaches other programs. */
function drawNotes() {
  const s = Cam.state,
    w = s.show || {},
    p = phone();
  const notes = [];
  if (s.problem)
    notes.push(
      `<div class="card hint"><span class="ic bad">${I('triangle-alert')}</span>` +
        `<div class="t">The picture can't be drawn<small>${esc(s.problem)}</small></div></div>`,
    );
  if (Cam.trouble && !s.problem)
    notes.push(
      `<div class="card hint"><span class="ic bad">${I('triangle-alert')}</span>` +
        '<div class="t">This window can\'t show the preview<small>Your calls still get the picture. ' +
        `${esc(Cam.trouble)}</small></div></div>`,
    );
  if (s.slow)
    notes.push(
      `<div class="card hint"><span class="ic">${I('triangle-alert')}</span><div class="t">This PC draws ` +
        'without a graphics card<small>LinkWand found none it can use, so the picture is smaller and may be ' +
        'less smooth. A newer graphics driver often helps.</small></div></div>',
    );
  if (s.live)
    notes.push(
      `<div class="card hint"><span class="ic">${I('video')}</span><div class="t">` +
        (s.flows || s.resting ? 'Your phone is the camera' : 'The phone is starting') +
        '<small>' +
        (s.resting
          ? 'It rests until a program or this page looks.'
          : s.watching.length
            ? `${esc(s.watching.map(x => x.name).join(' and '))} can see this picture.`
            : 'Pick LinkWand Webcam in your call.') +
        `</small></div><button class="b stop" id="stopcam">${I('circle-stop')}Stop</button></div>`,
    );
  if (s.mic.on)
    notes.push(
      `<div class="card hint" id="micon"><span class="ic bad">${I('mic')}</span>` +
        `<div class="t">Your phone's microphone is on<small>It goes to ${esc(s.mic.microphone)}</small>` +
        `<i class="meter"><b></b></i></div><button class="b stop" id="mutemic">${I('mic-off')}` +
        'Mute</button></div>',
    );
  else if (s.live && s.mic.problem)
    notes.push(
      `<div class="card hint"><span class="ic">${I('mic-off')}</span>` +
        `<div class="t">The phone's microphone is off<small>${esc(s.mic.problem)}` +
        ". Your PC's own microphone works as always.</small></div>" +
        '<button class="b" data-kind="sound">How it works</button></div>',
    );
  if (!s.live)
    notes.push(
      `<div class="card hint"><span class="ic">${I('smartphone')}</span><div class="t">` +
        (s.watching.length ? `${esc(s.watching[0].name)} is waiting for your camera` : 'Start it on the phone') +
        '<small>' +
        (p?.on
          ? 'Open LinkWand there and tap Webcam, or send a reminder. Only a tap on the phone turns its camera on.'
          : p
            ? "The phone isn't here right now. Open LinkWand on it."
            : 'Pair your phone first, on the Home page.') +
        '</small></div>' +
        (p?.on ? `<button class="b go" id="askphone">${I('bell-ring')}Remind my phone</button>` : '') +
        '</div>',
    );
  const first = s.book.met
    ? ''
    : '<div class="card part first"><h2>Your phone, as this PC\'s camera</h2><ol>' +
      '<li>Pick a look here. The drawn person stands in for you.</li>' +
      '<li>On the phone, tap Webcam and then Go live.</li>' +
      '<li>In Zoom, Meet, Teams or any other call, choose <b>LinkWand Webcam</b> as the camera.</li></ol>' +
      `<div class="row"><button class="b go" id="metcam">${I('check')}Got it</button></div></div>`;
  if (w.built_in !== false && 'older' in w) notes.push(reachCard(w));
  for (const [box, html] of [
    ['#notes', notes.join('')],
    ['#firstcam', first],
  ]) {
    const n = $(box);
    if (n.dataset.h !== html && !isHeld(n)) {
      n.innerHTML = html;
      n.dataset.h = html;
    }
  }
}

function reachCard(w) {
  const problem = w.problem ? `<small style="color:var(--bad)">${esc(w.problem)}</small>` : '';
  const card = (icon, title, text, buttons) =>
    `<div class="card hint"><span class="ic">${I(icon)}</span><div class="t">${title}<small>${text}` +
    `</small>${problem}</div>${buttons}</div>`;
  if (w.newer)
    return card(
      'check',
      'Every program can use it',
      w.renew
        ? 'This version brings a newer camera part. Windows asks for one yes.'
        : 'Close and open a program that was running before, and LinkWand Webcam is on its list.',
      w.renew
        ? '<button class="b go" data-way="newer" data-on="1">Update</button>'
        : '<button class="b" data-way="newer">Undo</button>',
    );
  if (!w.older)
    return card(
      'webcam',
      "Other programs can't see it yet",
      'Add LinkWand Webcam to their camera lists. This needs no administrator.',
      '<button class="b go" data-way="older" data-on="1">Add it</button>',
    );
  if (w.can_newer)
    return card(
      'webcam',
      "A program doesn't list it?",
      'Most do already. The Camera app and some from the Microsoft Store need one more step, and Windows ' +
        'asks an administrator for one yes.',
      '<button class="b" data-way="newer" data-on="1">Reach every program</button>',
    );
  return card(
    'check',
    'On the camera list of your programs',
    'Close and open a program that was running before. On Windows 10 the Camera app and some from the ' +
      "Microsoft Store can't show it.",
    '',
  );
}

// ---- doing things ----
function camClick(e) {
  const b = e.target.closest('button');
  if (!b || page !== 'cam') return;
  const d = b.dataset,
    on = id => b.id === id;
  if (d.kind) {
    Cam.kind = d.kind;
    drawGroup();
    syncCam();
  }
  if (d.scene) run(call('cam:scene', { to: d.scene }));
  if (d.react) run(call('cam:react', { kind: d.react }));
  if (d.look) {
    book().studio.from = d.look;
    syncCam();
    run(call('cam:look', { id: d.look }));
  }
  if (d.rm) dropLook(d.rm);
  if (d.pick) {
    tweak(d.pick, d.v === 'true' ? true : d.v === 'false' ? false : /^\d+$/.test(d.v) ? +d.v : d.v);
    drawGroup();
    syncCam();
  }
  if (d.sw) {
    tweak(d.sw, !read(d.sw));
    syncCam();
  }
  if (d.made) {
    tweak('studio.look.made', d.made);
    syncCam();
  }
  if (d.own) {
    tweak('studio.look.picture', d.own);
    syncCam();
  }
  if (d.rmown) run(call('cam:drop_picture', { name: d.rmown }));
  if (d.lens) {
    Cam.face = on('otherlens') && Cam.state.about.front ? Cam.state.about.lens : '';
    run(call('cam:phone', { v: { lens: d.lens } }));
  }
  if (d.way) {
    b.disabled = true;
    run(
      call('cam:show', { v: { way: d.way, on: !!d.on } })
        .then(() => toast(d.on ? 'Done. Pick LinkWand Webcam in your call.' : 'Undone'))
        .finally(() => call('cam:state').then(camNews)),
    );
  }
  if (on('stopcam')) run(call('cam:stop'));
  if (on('mutemic')) run(call('cam:mute'));
  if (on('askphone')) run(call('cam:want').then(() => toast('Your phone is asking you now')));
  if (on('metcam')) {
    tweak('met', true);
    drawNotes();
  }
  if (on('addpic')) addPicture();
  if (on('savelook')) saveLook();
  if (on('deskturn')) tweak('studio.desk.turn', (read('studio.desk.turn') + 1) % 4);
  if (on('torch')) run(call('cam:phone', { v: { torch: !Cam.state.about.torch } }));
  if (on('hold')) run(call('cam:phone', { v: { lock: !Cam.state.about.locked } }));
  if (d.pick || d.sw || d.w) keepWords();
}

function camInput(e) {
  const t = e.target,
    d = t.dataset;
  if (d.r) {
    Cam.held = t;
    tweak(d.r, +t.value);
    $(`[data-o="${d.r}"]`).textContent = Math.round(t.value * 100);
  }
  if (d.c) {
    Cam.held = t;
    tweak(d.c, t.value);
  }
  if (d.w) {
    tweak(d.w, t.value);
    if (d.w.startsWith('studio.tag') && t.value && !read('studio.tag.on')) tweak('studio.tag.on', true);
    syncCam();
    keepWords();
  }
  if (t.id === 'micto' && t.value) tweak('mic', t.value);
  if (t.id === 'zoom') {
    Cam.held = t;
    Cam.zoomed = Date.now();
    Cam.wanted = +t.value;
    $('#zoomo').textContent = `${(+t.value).toFixed(1)}x`;
    zoomTo(+t.value);
  }
}

/** A dragged slider asks for more than anybody can see, so the newest wish goes out a few times a second. */
function zoomTo(to) {
  if (Cam.zoomTo === null)
    setTimeout(() => {
      const zoom = Cam.zoomTo;
      Cam.zoomTo = null;
      call('cam:phone', { v: { zoom } }).catch(() => {});
    }, 50);
  Cam.zoomTo = to;
}

// A slider that was held shows what became of it.
addEventListener(
  'pointerup',
  () => {
    if (Cam.held)
      setTimeout(() => {
        Cam.held = null;
        if (page === 'cam' && Cam.state) syncCam();
      }, 0);
  },
  true,
);

async function addPicture() {
  if (!native) return toast('Only in the app');
  const files = await call('app:pick');
  if (files?.length) run(call('cam:picture', { path: files[0] }));
}
function saveLook() {
  sheet(
    '<div class="col"><h1>Save this look</h1>' +
      '<input class="field" id="lookname" maxlength="40" placeholder="My look" aria-label="Name">' +
      '<div class="row"><button class="b go" id="keeplook">Save</button>' +
      '<button class="b" data-x>Cancel</button></div></div>',
    (s, close) => {
      const save = () => {
        run(call('cam:save', { name: $('#lookname').value }));
        close();
        toast('Saved under Mine');
      };
      $('#keeplook').onclick = save;
      $('#lookname').onkeydown = e => {
        if (e.key === 'Enter') save();
      };
      setTimeout(() => $('#lookname')?.focus(), 0);
    },
  );
}
function dropLook(id) {
  const name = Cam.state.looks.find(n => n.id === id)?.name;
  sheet(
    `<div class="col"><h1>Delete ${esc(name)}?</h1><div class="row">` +
      '<button class="b bad" id="gone">Delete</button><button class="b" data-x>Keep it</button></div></div>',
    (s, close) => {
      $('#gone').onclick = () => {
        close();
        run(call('cam:drop', { id }));
      };
    },
  );
}

// ---- pictures ----
/**
 * Keeps asking for the newest pictures for as long as the page is open. The engine draws no faster than they are taken.
 */
function watchView() {
  const turn = ++Cam.turn;
  follow(
    turn,
    () => '/cam.raw',
    picture => draw($('#camview'), picture.frame, 0, 0, picture.frame.codedWidth, picture.frame.codedHeight),
  );
  follow(turn, looksInView, showLooks);
  watchSound(turn);
  call('cam:outlets').catch(() => {});
}

async function follow(turn, where, show) {
  while (turn === Cam.turn) {
    let rest = 12;
    const from = !document.hidden && page === 'cam' && where();
    if (!from) rest = 250;
    else {
      try {
        const picture = unpack(await (await fetch(from)).arrayBuffer());
        if (picture && turn === Cam.turn) show(picture, from);
        picture?.frame.close();
        trouble('');
      } catch (e) {
        trouble(String(e));
        rest = 500;
      }
    }
    await new Promise(done => setTimeout(done, rest));
  }
}

/** A cable that somebody installs right now shows up by itself, as long as the page about it is open. */
let lookedForCables = 0;
function lookForCables() {
  if (document.hidden || page !== 'cam' || Cam.kind !== 'sound' || Date.now() - lookedForCables < 3000) return;
  lookedForCables = Date.now();
  call('cam:outlets').catch(() => {});
}

/** Moves the little bar while the phone's microphone is on and somebody could see it. */
async function watchSound(turn) {
  while (turn === Cam.turn) {
    lookForCables();
    const seen = !document.hidden && page === 'cam' && Cam.state?.mic.on && $('.meter b');
    if (seen) seen.style.width = `${Math.sqrt(await call('cam:level').catch(() => 0)) * 100}%`;
    await new Promise(done => setTimeout(done, seen ? 80 : 400));
  }
}

/** A preview that stays black should never be a riddle. */
function trouble(why) {
  if (Cam.trouble === why) return;
  Cam.trouble = why;
  if (page === 'cam' && $('#notes')) drawNotes();
}

/**
 * Width, height, how many marks, the marks, and the picture just as the graphics card gave it: see `raw` in room.rs.
 */
function unpack(data) {
  if (data.byteLength < 6) return null;
  const [codedWidth, codedHeight, count] = new Uint16Array(data.slice(0, 6));
  const colorSpace = { matrix: 'bt709', primaries: 'bt709', transfer: 'iec61966-2-1', fullRange: false };
  const frame = new VideoFrame(new Uint8Array(data, 6 + count), {
    format: 'NV12',
    codedWidth,
    codedHeight,
    timestamp: 0,
    colorSpace,
  });
  return { frame, marks: new Uint8Array(data, 6, count) };
}

function draw(canvas, frame, x, y, w, h) {
  if (!canvas) return;
  if (canvas.width !== w || canvas.height !== h) {
    canvas.width = w;
    canvas.height = h;
  }
  canvas.getContext('2d').drawImage(frame, x, y, w, h, 0, 0, w, h);
}

/** The small picture of a look. It's kept, so coming back to a group shows it at once. */
function smallOf(id) {
  if (!Cam.small.has(id)) Cam.small.set(id, document.createElement('canvas'));
  return Cam.small.get(id);
}

/** Only the looks that can be seen are drawn. The one under the pointer comes first when there is no time for all. */
function looksInView() {
  const seen = [...document.querySelectorAll('#group [data-small]')].filter(x => {
    const r = x.getBoundingClientRect();
    return r.bottom > 0 && r.top < innerHeight;
  });
  const first = $('.cam .shot:hover [data-small]') || $('.cam .shot:focus-visible [data-small]');
  return (
    seen.length &&
    `/looks/${seen
      .slice(0, 40)
      .map(x => x.dataset.small + (x === first ? '!' : ''))
      .join(',')}`
  );
}

function showLooks({ frame, marks }, from) {
  const names = from.slice(7).replace('!', '').split(','),
    abreast = Math.min(4, names.length);
  const w = frame.codedWidth / abreast,
    h = frame.codedHeight / Math.ceil(names.length / 4);
  names.forEach((id, i) => {
    if (marks[i]) draw(smallOf(id), frame, (i % 4) * w, Math.floor(i / 4) * h, w, h);
  });
}

// ---- words: drawn here, because a browser knows every script and font ----
function keepWords() {
  const s = Cam.state?.book?.studio;
  if (!s) return;
  const key = JSON.stringify([s.tag, s.away, s.look.first, s.look.second]);
  if (Cam.wordsFor === key && Cam.state.words.away) return;
  const first = !Cam.wordsFor;
  if (first && Cam.state.words.away && Cam.state.words.tag === (s.tag.on && !!s.tag.name)) {
    Cam.wordsFor = key;
    return;
  }
  Cam.wordsFor = key;
  clearTimeout(Cam.words);
  Cam.words = setTimeout(() => {
    const send = (name, canvas) =>
      call('cam:words', { name, data: canvas ? canvas.toDataURL('image/png').split(',')[1] : '' }).catch(() => {});
    send('tag', s.tag.on && s.tag.name ? drawTag(s) : null);
    send('away', drawAway(s));
  }, 350);
}
function sheetOf() {
  const c = document.createElement('canvas');
  c.width = 1920;
  c.height = 1080;
  return [c, c.getContext('2d')];
}
const FACE = '"Segoe UI Variable Display","Segoe UI",Inter,system-ui,sans-serif';
function fitText(g, text, font, size, most) {
  do {
    g.font = font.replace('$', size);
    size -= 2;
  } while (g.measureText(text).width > most && size > 18);
  return g.measureText(text).width;
}

function drawTag(s) {
  const [c, g] = sheetOf(),
    t = s.tag;
  const wide = fitText(g, t.name, `650 $px ${FACE}`, 52, 820),
    nameFont = g.font;
  const under = t.line ? fitText(g, t.line, `500 $px ${FACE}`, 32, 820) : 0,
    lineFont = g.font;
  const w = Math.max(wide, under) + 84,
    h = t.line ? 142 : 100,
    y = 1080 - 72 - h,
    x = t.right ? 1920 - 72 - w : 72;
  const hue = g.createLinearGradient(x, y, x + w, y + h);
  hue.addColorStop(0, s.look.first);
  hue.addColorStop(1, s.look.second);
  g.beginPath();
  g.roundRect(x, y, w, h, 28);
  if (t.style === 'glass') {
    g.fillStyle = 'rgba(10,14,24,.62)';
    g.fill();
    g.strokeStyle = 'rgba(255,255,255,.28)';
    g.lineWidth = 2;
    g.stroke();
    g.beginPath();
    g.roundRect(x + 20, y + 24, 7, h - 48, 4);
    g.fillStyle = hue;
    g.fill();
  }
  if (t.style === 'solid') {
    g.fillStyle = hue;
    g.fill();
  }
  if (t.style === 'neon') {
    g.shadowColor = s.look.first;
    g.shadowBlur = 34;
    g.fillStyle = 'rgba(6,8,16,.78)';
    g.fill();
    g.strokeStyle = hue;
    g.lineWidth = 5;
    g.stroke();
    g.shadowBlur = 0;
  }
  if (t.style === 'plain') {
    g.shadowColor = 'rgba(0,0,0,.85)';
    g.shadowBlur = 16;
  }
  const ink = t.style === 'solid' && bright(s.look.first) ? '#0a0e18' : '#fff';
  g.fillStyle = ink;
  g.textBaseline = 'middle';
  g.font = nameFont;
  g.fillText(t.name, x + 46, y + (t.line ? 50 : 51));
  if (t.line) {
    g.globalAlpha = 0.86;
    g.font = lineFont;
    g.fillText(t.line, x + 46, y + 100);
  }
  return c;
}
function drawAway(s) {
  const [c, g] = sheetOf();
  const text = s.away || 'Back in a moment';
  fitText(g, text, `650 $px ${FACE}`, 104, 1600);
  g.textAlign = 'center';
  g.textBaseline = 'middle';
  g.fillStyle = '#fff';
  g.shadowColor = 'rgba(0,0,0,.55)';
  g.shadowBlur = 40;
  g.fillText(text, 960, 540);
  return c;
}
function bright(hex) {
  const n = parseInt(hex.slice(1), 16);
  return (n >> 16) * 0.3 + ((n >> 8) & 255) * 0.59 + (n & 255) * 0.11 > 140;
}
