// Heroicons (outline, 24px) rendered inline. Markup anywhere in the app asks for an icon with
// <i data-icon="name"></i>; renderIcons() swaps each placeholder for the matching SVG.
// Only the icons listed here are bundled, so add the file to this map to use a new one.
import archiveBox from 'heroicons/24/outline/archive-box.svg';
import arrowDownTray from 'heroicons/24/outline/arrow-down-tray.svg';
import arrowPath from 'heroicons/24/outline/arrow-path.svg';
import arrowRightEndOnRectangle from 'heroicons/24/outline/arrow-right-end-on-rectangle.svg';
import arrowRightStartOnRectangle from 'heroicons/24/outline/arrow-right-start-on-rectangle.svg';
import arrowTopRightOnSquare from 'heroicons/24/outline/arrow-top-right-on-square.svg';
import arrowUpTray from 'heroicons/24/outline/arrow-up-tray.svg';
import bars3 from 'heroicons/24/outline/bars-3.svg';
import bolt from 'heroicons/24/outline/bolt.svg';
import bookOpen from 'heroicons/24/outline/book-open.svg';
import bugAnt from 'heroicons/24/outline/bug-ant.svg';
import chartBar from 'heroicons/24/outline/chart-bar.svg';
import checkCircle from 'heroicons/24/outline/check-circle.svg';
import check from 'heroicons/24/outline/check.svg';
import clipboardDocumentCheck from 'heroicons/24/outline/clipboard-document-check.svg';
import clipboardDocument from 'heroicons/24/outline/clipboard-document.svg';
import clock from 'heroicons/24/outline/clock.svg';
import cloudArrowUp from 'heroicons/24/outline/cloud-arrow-up.svg';
import commandLine from 'heroicons/24/outline/command-line.svg';
import cube from 'heroicons/24/outline/cube.svg';
import documentText from 'heroicons/24/outline/document-text.svg';
import exclamationTriangle from 'heroicons/24/outline/exclamation-triangle.svg';
import funnel from 'heroicons/24/outline/funnel.svg';
import inboxStack from 'heroicons/24/outline/inbox-stack.svg';
import informationCircle from 'heroicons/24/outline/information-circle.svg';
import key from 'heroicons/24/outline/key.svg';
import link from 'heroicons/24/outline/link.svg';
import lockClosed from 'heroicons/24/outline/lock-closed.svg';
import magnifyingGlass from 'heroicons/24/outline/magnifying-glass.svg';
import moon from 'heroicons/24/outline/moon.svg';
import noSymbol from 'heroicons/24/outline/no-symbol.svg';
import pencilSquare from 'heroicons/24/outline/pencil-square.svg';
import plus from 'heroicons/24/outline/plus.svg';
import puzzlePiece from 'heroicons/24/outline/puzzle-piece.svg';
import serverStack from 'heroicons/24/outline/server-stack.svg';
import shieldCheck from 'heroicons/24/outline/shield-check.svg';
import shieldExclamation from 'heroicons/24/outline/shield-exclamation.svg';
import signal from 'heroicons/24/outline/signal.svg';
import sparkles from 'heroicons/24/outline/sparkles.svg';
import sun from 'heroicons/24/outline/sun.svg';
import trash from 'heroicons/24/outline/trash.svg';
import users from 'heroicons/24/outline/users.svg';
import xMark from 'heroicons/24/outline/x-mark.svg';

export const ICONS = {
  'archive-box': archiveBox,
  'arrow-down-tray': arrowDownTray,
  'arrow-path': arrowPath,
  'arrow-right-end-on-rectangle': arrowRightEndOnRectangle,
  'arrow-right-start-on-rectangle': arrowRightStartOnRectangle,
  'arrow-top-right-on-square': arrowTopRightOnSquare,
  'arrow-up-tray': arrowUpTray,
  'bars-3': bars3,
  'bolt': bolt,
  'book-open': bookOpen,
  'bug-ant': bugAnt,
  'chart-bar': chartBar,
  'check-circle': checkCircle,
  'check': check,
  'clipboard-document-check': clipboardDocumentCheck,
  'clipboard-document': clipboardDocument,
  'clock': clock,
  'cloud-arrow-up': cloudArrowUp,
  'command-line': commandLine,
  'cube': cube,
  'document-text': documentText,
  'exclamation-triangle': exclamationTriangle,
  'funnel': funnel,
  'inbox-stack': inboxStack,
  'information-circle': informationCircle,
  'key': key,
  'link': link,
  'lock-closed': lockClosed,
  'magnifying-glass': magnifyingGlass,
  'moon': moon,
  'no-symbol': noSymbol,
  'pencil-square': pencilSquare,
  'plus': plus,
  'puzzle-piece': puzzlePiece,
  'server-stack': serverStack,
  'shield-check': shieldCheck,
  'shield-exclamation': shieldExclamation,
  'signal': signal,
  'sparkles': sparkles,
  'sun': sun,
  'trash': trash,
  'users': users,
  'x-mark': xMark,
};

const SVG_NS = 'http://www.w3.org/2000/svg';
const template = typeof document === 'undefined' ? null : document.createElement('template');

/** The <svg> element for an icon name, or null when the name is unknown. */
export function iconElement(name) {
  const markup = ICONS[name];
  if (!markup || !template) return null;
  template.innerHTML = markup.trim();
  const svg = template.content.firstElementChild;
  return svg ? svg.cloneNode(true) : null;
}

/** Replaces every <i data-icon="…"> placeholder under `root` with its SVG, keeping its classes. */
export function renderIcons(root = document) {
  root.querySelectorAll('[data-icon]').forEach((placeholder) => {
    // An already rendered <svg> is only redone when its requested icon changed since.
    if (placeholder.namespaceURI === SVG_NS && placeholder.getAttribute('data-icon-rendered') === placeholder.getAttribute('data-icon')) return;
    const svg = iconElement(placeholder.getAttribute('data-icon'));
    if (!svg) {
      console.warn(`Unknown icon "${placeholder.getAttribute('data-icon')}"`);
      return;
    }
    svg.setAttribute('data-icon', placeholder.getAttribute('data-icon'));
    svg.setAttribute('data-icon-rendered', placeholder.getAttribute('data-icon'));
    svg.setAttribute('aria-hidden', 'true');
    // Heroicons carry no intrinsic size; CSS classes (size-4 etc.) override these attributes.
    svg.setAttribute('width', '24');
    svg.setAttribute('height', '24');
    svg.removeAttribute('data-slot');
    const classes = placeholder.getAttribute('class');
    if (classes) svg.setAttribute('class', classes);
    placeholder.replaceWith(svg);
  });
}
