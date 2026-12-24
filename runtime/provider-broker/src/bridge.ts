import { createAssistantMessageEventStream } from '@earendil-works/pi-ai';
import type { ExtensionAPI } from '@earendil-works/pi-coding-agent';
import { bridgeConfig } from './client.mjs';

export default async function (pi: ExtensionAPI) {
  const config = await bridgeConfig(createAssistantMessageEventStream, '/run/seed-broker/bridge.sock');
  pi.registerProvider('seed-broker', config);
}
