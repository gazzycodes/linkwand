// The last script of the page: all the others are there, so it can begin.
'use strict';

// Files dropped in a normal browser have no path; the app's own window handles drops itself.
addEventListener('contextmenu', e => {
  if (!e.target.closest('input')) e.preventDefault();
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) {
    refresh();
  }
});
refresh().then(() => {
  if (S && S.pairing && !S.phones.length) go('home');
  if (S && S.phones.length) setTimeout(() => burst(), 250);
});
