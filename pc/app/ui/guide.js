// The guide. Every new thing the app can do gets its entry here in the same version.
'use strict';

const TIPS = [
  [
    'Start',
    [
      [
        'qr-code',
        'Pair a phone',
        'Install LinkWand on the phone, tap Scan the code and point it at the code here. Then say yes on ' +
          'this screen. Both have to be on the same Wi-Fi.',
      ],
      [
        'shield-check',
        'What the phone allows',
        'Photos, files, its notifications, the camera and running in the background are asked on the phone, ' +
          'one at a time. If something is off, press Ask on the phone here. The question comes up there, and ' +
          'the page here fills by itself once it is allowed.',
      ],
      [
        'battery-charging',
        'If the link drops after a while',
        'Some phones close apps to save battery. In LinkWand on the phone, open Settings and allow Stay ' +
          'awake for your PC. Its guide has the extra steps for each brand.',
      ],
    ],
  ],
  [
    'Clipboard',
    [
      [
        'clipboard',
        'One clipboard',
        'Copy here, paste there. From the phone it takes one tap: the button in Quick Settings, or Send to ' +
          'PC in the menu over selected text.',
      ],
      [
        'arrow-down-left',
        'On and off, each way',
        'Two switches at the top: copies to the phone, and copies from it. The phone has the same two, and ' +
          'they are in the menu beside the clock too. While a way is off nothing is kept for later, and To ' +
          'phone still sends just that one.',
      ],
      [
        'clipboard-copy',
        'Copies',
        'The last 30 things copied on either side, to use again. They are gone when LinkWand closes, and ' +
          'what a password manager marks as private never gets there.',
      ],
    ],
  ],
  [
    'Files and photos',
    [
      [
        'send',
        'Send files and folders',
        'Drop them anywhere on this window: any kind of file, and whole folders with everything in them, ' +
          "empty ones too. Or right click a file, Send to, My phone. If something can't be read, or is only a " +
          'link, both devices say its name. A name that starts with a dot gets a _ in front, because Android ' +
          'hides such files. On the phone, use Share and pick LinkWand.',
      ],
      [
        'folder',
        'Drop into a folder on the phone',
        'Open Browse phone, Files, and a folder. What you drop now goes right in there, or into the folder ' +
          'below the pointer. A line at the bottom says where.',
      ],
      [
        'hand',
        'Drag things off the phone',
        'In Browse phone, take hold of a photo, a file or a folder and drag it out of the window. A small ' +
          'card follows the pointer and names the folder it would land in: the desktop, or a folder that is ' +
          'open in Explorer. Several chosen ones go together. <kbd>Esc</kbd>, or letting go on LinkWand, puts ' +
          'them back.',
      ],
      [
        'images',
        'Browse the phone',
        'See its photos and folders here and save what you want, without a cable. New photos show up by themselves.',
      ],
      [
        'layout-grid',
        'Albums and order',
        'Albums shows the folders of the phone, like Camera and Screenshots, each with its number of photos. ' +
          'Above the photos you can show only photos, videos or screenshots, choose the order, by when they ' +
          'were taken, when they came to the phone, or how large they are, and go straight to a month. It ' +
          'stays that way until you change it. Albums made inside an app, like Google Photos, are kept by that ' +
          "app and don't show up here.",
      ],
      [
        'folder',
        'Where things are saved',
        'Without a choice everything lands in Downloads, in the folder From phone. In Settings you can ' +
          'choose a folder for files and another one for photos and videos, and go back with one click. Save ' +
          'to… asks for a folder just this once. If a chosen folder is gone, things go to the usual place and ' +
          'Transfers says so.',
      ],
      [
        'check',
        'Choose several',
        'Click files, or the ring on a photo. Hold <kbd>Shift</kbd> for everything in between, ' +
          '<kbd>Ctrl</kbd> <kbd>A</kbd> takes all and <kbd>Esc</kbd> none. A bar at the bottom shows how many ' +
          'and how large, with Save to this PC. Saving clears the choice, and Transfers has Try again if one ' +
          'fails.',
      ],
      [
        'download',
        'Transfers',
        'Everything that moves, with Open and Show in folder. If the link breaks, it goes on where it ' +
          'stopped. What failed or was stopped has Try again. ',
      ],
    ],
  ],
  NOTICE_TIPS,
  [
    'Control and grab',
    [
      [
        'mouse-pointer-2',
        'Trackpad',
        'Lay the phone flat and slide. Tap to click, two fingers to scroll or right click, three fingers for ' +
          "windows and desktops. Type opens the phone's keyboard.",
      ],
      [
        'hand',
        'Lean back',
        'Hold the round pad, turn the phone, and the pointer follows. Media and volume are under your thumb.',
      ],
      [
        'scan-line',
        'Point to grab',
        'Hold the phone up at this screen and rest the crosshair on something. Its name says what you would ' +
          'get. Tap Grab, and it is on your phone. In a web page it finds the link you aim at, also on the ' +
          'picture of a video or a product. The light on the phone holds on to the nearest link, file or ' +
          'window while your hand shakes, and Tune on the phone says how strongly. Text gives you the words of ' +
          'any window, and Picture a picture of it. In File Explorer it takes the file you aim at, what is ' +
          'selected, or the folder of the tab you see. Swipe up to throw something back.',
      ],
    ],
  ],
  [
    'Webcam',
    [
      [
        'video',
        'Phone as webcam',
        'Tap Webcam on the phone, then Go live, and pick LinkWand Webcam in your call. Looks, backgrounds, ' +
          'light and your name are on the Webcam page here.',
      ],
      [
        'mic',
        'Phone as microphone',
        "Your call can keep this PC's own microphone. To use the phone's, tap Use this phone's microphone " +
          "there while you're live. The PC needs a virtual audio cable for it, and Microphone on the Webcam " +
          'page says how that works. It is off until you switch it on, and Mute closes it for real.',
      ],
      [
        'smartphone',
        'Upright or sideways',
        'Both work, and you can turn the phone during a call. Held upright, you stay as large as sideways. ' +
          'Your background fills the sides, or a soft blur of your room when you have none. On the phone, the ' +
          'bright part of the preview is what others see.',
      ],
      [
        'crop',
        'Follow me and Closer',
        'Under Framing on the Webcam page. Follow me keeps your whole head in the picture while you move, ' +
          'and waits when you leave. Without it the picture is set up once by where you sit, and only moves ' +
          'again after your head has been cut off for a moment. Closer zooms in on you, and so does Zoom under ' +
          'Camera while it shows you.',
      ],
      [
        'flip-horizontal-2',
        'Words look backwards?',
        'Meet, Zoom and Teams show you your own picture as in a mirror, so the away card and words you hold ' +
          'up look backwards to you. Others read them properly. Leave Mirror for others off.',
      ],
      [
        'sun',
        'A dark room',
        'Light on your face does more than any setting: a lamp or a window in front of you, never behind. In ' +
          'the dark every camera gets grainy, and the edge around you gets rougher. Under Light, Help in a ' +
          'dark room takes out some of the grain and is on by itself.',
      ],
      [
        'layers',
        'Face to desk',
        'Tip the phone so its camera looks down, and the picture cuts to your desk. Tip it back for your face.',
      ],
      [
        'user',
        'Face, Desk and Away',
        'Three buttons for what others see. Face shows you, with your look. Desk is for a phone that looks ' +
          'down at your table: others see it plain and whole, so looks and Follow me are off there. The back ' +
          'camera is the better one for it, and a button offers it. Away hides you behind a card with your ' +
          'words, until you press Face or Desk.',
      ],
      [
        'coffee',
        'Short break',
        'Put a hand over the lens, or press Away: others see your away card instead of you. After the button ' +
          'only Face or Desk shows you again, so you can pick the phone up.',
      ],
      [
        'power',
        'When it ends',
        'The phone always shows that it is live, and one tap there stops it. The Stop button here does too. ' +
          'The phone rests its camera while no program looks.',
      ],
    ],
  ],
  [
    'Stop and private',
    [
      [
        'pause',
        'Stop it',
        'The Pause button at the top, or <kbd>Ctrl</kbd> <kbd>Alt</kbd> <kbd>.</kbd> on this keyboard, stops ' +
          'the phone at once. In Settings you can switch off single things, like the mouse or seeing the ' +
          'screen.',
      ],
      ['bell-ring', 'Find the phone', 'Ring my phone on the first page makes it ring, even when it is on silent.'],
      [
        'lock',
        'Private',
        'Only a phone you paired gets in. Everything is encrypted and stays on your own network. There is no account.',
      ],
      [
        'triangle-alert',
        "What it can't do",
        'Windows protects the lock screen, the "allow changes" question and programs run as administrator, ' +
          "like Task Manager. The phone's pointer moves across them, with a small lock beside it, but clicks " +
          "and keys don't get in. Use the real mouse there. When such a program is in front, moving the " +
          'pointer from the phone puts it in the background, without closing it, because Windows would ignore ' +
          'the phone everywhere else too.',
      ],
      [
        'wifi-off',
        "They don't find each other",
        'Check that both are on the same Wi-Fi, not a guest network, and that no VPN is on. Otherwise type ' +
          "the phone's address in Settings here. The phone shows it at the end of its Settings.",
      ],
    ],
  ],
];
function guide(m) {
  put(
    m,
    'guide',
    '<div><h1 style="margin-bottom:4px">What you can do</h1>' +
      TIPS.map(
        ([h, l]) =>
          `<h2 class="sec">${h}</h2><div class="guide">` +
          l
            .map(
              ([i, t, d]) =>
                `<div class="card"><span class="ic">${I(i)}</span><h3>${t}</h3><p class="dim">${d}</p></div>`,
            )
            .join('') +
          '</div>',
      ).join('') +
      '</div>',
  );
}
