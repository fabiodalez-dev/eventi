// @zxing/library 0.22+ is compiled by TypeScript 6 with esModuleInterop: its
// CommonJS entry re-exports every class through __importDefault(...).default,
// a form Node's CommonJS export detection does not recognise. Node therefore
// exposes almost none of its named exports to `import { … }`, while Vite
// bundles the package's ESM build and is unaffected. This loader hook lets the
// Node tests import the real package (and resources/js/ticket-qr-reader.js,
// which imports it by name) by wrapping the CommonJS entry in an ES module
// that re-exports every key require() returns.
import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';

const require = createRequire(import.meta.url);
const entry = require.resolve('@zxing/library');
const entryUrl = pathToFileURL(entry).href;

export async function load(url, context, nextLoad) {
    if (url !== entryUrl) return nextLoad(url, context);
    const names = Object.keys(require(entry)).filter((name) => /^[A-Za-z_$][\w$]*$/.test(name) && name !== 'default');
    return {
        format: 'module',
        shortCircuit: true,
        source: `import { createRequire } from 'node:module';\nconst library = createRequire(${JSON.stringify(entryUrl)})(${JSON.stringify(entry)});\nexport default library;\nexport const { ${names.join(', ')} } = library;\n`,
    };
}
