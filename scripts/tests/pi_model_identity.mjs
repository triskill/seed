// Offline Pi 0.84.2 resolver probe. No CLI, auth, settings, or provider calls.
// Import-only dependencies are stubbed; the complete resolver is unmodified.
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { pathToFileURL } from 'node:url';
const root = process.argv[2];
if (JSON.parse(fs.readFileSync(path.join(root, 'package.json'))).version !== '0.84.2') {
  throw new Error('Expected public Pi 0.84.2 bundle');
}
const { MODELS } = await import(pathToFileURL(path.join(root, 'node_modules/@earendil-works/pi-ai/dist/models.generated.js')));
const models = Object.values(MODELS).flatMap(p => Object.values(p));
const context = vm.createContext({console});
const resolver = new vm.SourceTextModule(fs.readFileSync(path.join(root, 'dist/core/model-resolver.js'), 'utf8'), {context});
await resolver.link(specifier => {
  const exports = {
    '@earendil-works/pi-ai': {modelsAreEqual: (a,b) => a.provider === b.provider && a.id === b.id},
    chalk: {default: {yellow: x => x}},
    minimatch: {minimatch: () => {throw new Error('Scope matching outside probe');}},
    '../cli/args.js': {isValidThinkingLevel: x => ['off','minimal','low','medium','high','xhigh','max'].includes(x)},
    './defaults.js': {DEFAULT_THINKING_LEVEL: 'medium'},
  }[specifier];
  if (!exports) throw new Error(`Unexpected dependency: ${specifier}`);
  return new vm.SyntheticModule(Object.keys(exports), function () {
    for (const [key,value] of Object.entries(exports)) this.setExport(key,value);
  }, {context});
});
await resolver.evaluate();
let input = '';
for await (const chunk of process.stdin) input += chunk;
const results = JSON.parse(input).map(argv => {
  const value = flag => argv.includes(flag) ? argv[argv.indexOf(flag)+1] : undefined;
  const result = resolver.namespace.resolveCliModel({cliProvider: value('--provider'), cliModel: value('--model'), cliThinking: value('--thinking'), modelRuntime: {getModels: () => models, hasConfiguredAuth: () => false}});
  return {provider: result.model?.provider, id: result.model?.id, error: result.error};
});
console.log(JSON.stringify(results));
