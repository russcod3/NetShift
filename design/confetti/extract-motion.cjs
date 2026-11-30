// Regenerate native motion data from the two authoritative Figma exports in this folder.
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '../..');
const design = fs.readFileSync(path.join(__dirname, 'figma-design.tsx'), 'utf8');
const motion = JSON.parse(fs.readFileSync(path.join(__dirname, 'figma-motion.json'), 'utf8'));
const assets = Object.fromEntries([...design.matchAll(/const (img\w+) = "\.\/svg\/([^"]+)";/g)].map(m => [m[1], m[2]]));
const byId = Object.fromEntries(motion.nodes.map(node => [node.nodeId, node]));
function tracks(css = '') {
  const result = {};
  for (const block of css.matchAll(/@keyframes\s+([\w-]+)\s*\{((?:[^{}]|\{[^{}]*\})*)\}/g)) {
    for (const frame of block[2].matchAll(/([\d.]+)%\s*\{([^{}]*)\}/g)) {
      const properties = {};
      for (const statement of frame[2].split(';')) {
        const separator = statement.indexOf(':');
        if (separator > 0) properties[statement.slice(0, separator).trim()] = statement.slice(separator + 1).trim();
      }
      const easing = properties['animation-timing-function'];
      const curve = easing?.match(/cubic-bezier\(([^)]+)\)/)?.[1].split(',').map(Number) ?? (easing === 'step-end' ? 'hold' : null);
      for (const [property, value] of Object.entries(properties)) {
        if (property === 'animation-timing-function') continue;
        const name = { opacity: 'alpha', '--motion-rotate': 'rotation', '--rotate-transform': 'rotation',
          '--motion-scale-y': 'scaleY', '--scale-transform': 'scale', '--motion-translate-x': 'x',
          '--motion-translate-y': 'y', 'stroke-dasharray': 'trim' }[property];
        let fields;
        if (property === 'translate') {
          const values = value.match(/-?[\d.]+/g).map(Number);
          fields = [['x', values[0]], ['y', values[1]]];
        } else if (name) fields = [[name, parseFloat(value)]];
        else throw new Error('Unsupported motion property: ' + property);
        for (const [field, number] of fields) {
          (result[field] ??= []).push({ t: Number(frame[1]) * 70, v: number, ...(curve ? { e: curve } : {}) });
        }
      }
    }
  }
  return result;
}
const nodes = [];
for (const match of design.matchAll(/<(motion\.div|div)\b([^>]*\bdata-node-id="([^"]+)"[^>]*\bdata-name="([^"]+)"[^>]*)>/g)) {
  const [opening, tag, attributes, id, name] = match;
  if (id === '8:13039') continue;
  const classes = attributes.match(/className="([^"]*)"/)?.[1] ?? '';
  const number = property => {
    const value = classes.match(new RegExp(property + '-\\[(-?[\\d.]+)px\\]'));
    return value ? Number(value[1]) : null;
  };
  const side = number('size'), x = number('left'), y = number('top'), w = number('w') ?? side, h = number('h') ?? side;
  if ([x, y, w, h].some(value => value == null)) throw new Error('Missing geometry: ' + name);
  const body = design.slice(match.index + opening.length, design.indexOf('</' + tag + '>', match.index + opening.length));
  const asset = name === 'Head' ? null : body.match(/src=\{(img\w+)\}/)?.[1];
  const color = classes.match(/bg-\[var\([^,]+,(#[\da-fA-F]+)\)\]/)?.[1];
  nodes.push({ id, name, x, y, w, h, ...(asset ? { asset: assets[asset] } : {}), ...(color ? { color } : {}),
    ...(name === 'Head dot' ? { parent: '8:13046' } : {}),
    ...(['Ring track', 'Ring progress', 'Check'].includes(name) ? { padded: true } : {}),
    tracks: tracks(byId[id]?.codeSnippets?.css) });
}
const head = nodes.find(node => node.name === 'Head');
for (const node of nodes) if (node.parent === head.id) { node.x += head.x; node.y += head.y; }
if (nodes.length !== 113 || nodes.filter(node => node.name.startsWith('Confetti ')).length !== 100)
  throw new Error('Incomplete Figma burst inventory.');
if (new Set(nodes.map(node => node.asset).filter(Boolean)).size !== 36) throw new Error('Missing Figma artwork.');
const scene = { source: { fileKey: 'k73lIwiJuXYlwX5hZe42zV', nodeId: '8:13039', durationMs: 7000, loop: 'loop' },
  center: [540, 860], width: 1080, playFromMs: 1300, holdSuccessAtMs: 5200, nodes };
fs.writeFileSync(path.join(root, 'app/src/main/res/raw/completion_burst.json'), JSON.stringify(scene) + '\n');
console.log('Imported 100 confetti particles and all of their original keyframes.');
