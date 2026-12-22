import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';

const frontendDir = path.dirname(fileURLToPath(import.meta.url));
const outputFile = path.resolve(frontendDir, '../src/main/resources/static/vendor.js');
const result = await build({
  entryPoints: [path.join(frontendDir, 'vendor-entry.js')],
  bundle: true,
  format: 'esm',
  target: 'es2022',
  minify: true,
  legalComments: 'external',
  metafile: true,
  outfile: outputFile,
});

const packages = new Map();
for (const input of Object.keys(result.metafile.inputs)) {
  const marker = 'node_modules/';
  const markerIndex = input.indexOf(marker);
  if (markerIndex < 0) continue;

  const parts = input.slice(markerIndex + marker.length).split('/');
  const packageParts = parts[0].startsWith('@') ? parts.slice(0, 2) : parts.slice(0, 1);
  const packageDir = path.join(frontendDir, 'node_modules', ...packageParts);
  const metadata = JSON.parse(await fs.readFile(path.join(packageDir, 'package.json'), 'utf8'));
  packages.set(metadata.name, { directory: packageDir, metadata });
}

const notices = [await fs.readFile(`${outputFile}.LEGAL.txt`, 'utf8').then((text) => text.trimEnd())];
for (const { directory, metadata } of [...packages.values()].sort((a, b) => a.metadata.name < b.metadata.name ? -1 : a.metadata.name > b.metadata.name ? 1 : 0)) {
  const entries = (await fs.readdir(directory)).filter((name) => /^(license|copying|notice)(\.|$)/i.test(name)).sort();
  const license = typeof metadata.license === 'string' ? metadata.license : JSON.stringify(metadata.license);
  notices.push(`\n\n${'='.repeat(72)}\n${metadata.name}@${metadata.version}\nSPDX license: ${license}`);

  if (entries.length > 0) {
    for (const entry of entries) {
      notices.push(`\n\n--- ${entry} ---\n${(await fs.readFile(path.join(directory, entry), 'utf8')).trimEnd()}`);
    }
  } else if (metadata.name === '@bufbuild/protobuf') {
    const upstreamLicense = await fs.readFile(path.join(frontendDir, 'license-texts', '@bufbuild-protobuf-LICENSE.txt'), 'utf8');
    notices.push(`\n\n--- Upstream LICENSE (Apache-2.0) ---\n${upstreamLicense.trimEnd()}`);

    const varint = await fs.readFile(path.join(directory, 'dist/esm/wire/varint.js'), 'utf8');
    const bsdHeader = varint.match(/^(?:\/\/.*\n)+/u)?.[0];
    if (!bsdHeader) throw new Error('找不到 @bufbuild/protobuf 的 BSD 授權標頭');
    const bsdText = bsdHeader.split('\n').map((line) => line.replace(/^\/\/ ?/u, '')).join('\n').trimEnd();
    notices.push(`\n\n--- BSD-3-Clause notice from dist/esm/wire/varint.js ---\n${bsdText}`);
  } else {
    throw new Error(`套件 ${metadata.name} 未附上授權文字`);
  }
}

await fs.writeFile(`${outputFile}.LEGAL.txt`, `${notices.join('\n')}\n`);
console.log(`已寫入 ${outputFile} 與隨附套件的授權聲明。`);
