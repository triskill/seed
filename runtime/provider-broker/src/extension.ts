import { createAssistantMessageEventStream } from '@earendil-works/pi-ai';
import type { ExtensionAPI } from '@earendil-works/pi-coding-agent';
import { providerConfig } from './provider.mjs';

// Catalog/control fixture only. No transport is installed by loading this extension.
export default function (pi: ExtensionAPI) {
  pi.registerProvider('seed-broker', providerConfig(createAssistantMessageEventStream, (_, emit) => {
    emit('{"type":"error","code":"REJECTED"}\n');
  }));
}
