import { createAssistantMessageEventStream } from '@earendil-works/pi-ai';
import type { ExtensionAPI } from '@earendil-works/pi-coding-agent';
import { Type } from 'typebox';
import { providerConfig } from '../src/provider.mjs';

// Test-only scripted peer, separate from the fail-closed catalog extension.
export default function (pi: ExtensionAPI) {
  pi.registerTool({
    name: 'synthetic_echo', label: 'Synthetic echo', description: 'Echo a synthetic value',
    parameters: Type.Object({ value: Type.String() }),
    async execute(_id, args) {
      return { content: [{ type: 'text', text: args.value }], details: {} };
    },
  });
  let turn = 0;
  pi.registerProvider('seed-broker', providerConfig(createAssistantMessageEventStream, (raw, emit) => {
    const { messages, tools } = JSON.parse(raw);
    if (tools.length !== 1 || tools[0].function.name !== 'synthetic_echo') throw Error('unexpected tools');
    const last = messages.at(-1);
    const send = event => emit(JSON.stringify(event) + '\n');
    if (++turn === 1 && last.role === 'user' && last.content === 'synthetic ping') {
      send({ type: 'tool_delta', index: 0, id: 'one', name: 'synthetic_echo', arguments: '{"value":' });
      send({ type: 'tool_delta', index: 0, arguments: '"ping"}' });
      send({ type: 'success', finish_reason: 'tool_calls' });
    } else if (turn === 2 && last.role === 'tool' && last.tool_call_id === 'one' && last.content === 'ping') {
      send({ type: 'text', text: 'synthetic pong' });
      send({ type: 'usage', input_tokens: 4, output_tokens: 2, total_tokens: 6 });
      send({ type: 'success', finish_reason: 'stop' });
    } else throw Error('unexpected turn');
  }));
}
