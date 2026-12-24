export function check(ok) {
  if (!ok) throw new Error('Invalid broker data');
}

export function string(value, limit = 65536) {
  check(typeof value === 'string' && value.length <= limit && value.isWellFormed());
  return value;
}

export function name(value) {
  check(/^[a-zA-Z0-9_-]{1,64}$/.test(string(value, 64)));
  return value;
}

export function object(value, allowed) {
  check(value && Object.getPrototypeOf(value) === Object.prototype);
  if (allowed) check(Object.keys(value).every(key => allowed.includes(key)));
  return value;
}

function array(value, limit = 256) {
  check(Array.isArray(value) && value.length <= limit);
  return value;
}

// Bound expansion (including shared subtrees) before serializing Pi input.
export function encode(root) {
  let nodes = 0, chars = 0;
  function visit(value, depth) {
    check(depth <= 16 && ++nodes <= 8192);
    if (typeof value === 'string') chars += string(value).length;
    else if (Array.isArray(value)) array(value).forEach(item => visit(item, depth + 1));
    else if (value && typeof value === 'object') {
      for (const key of Object.keys(object(value))) {
        chars += string(key, 256).length;
        visit(value[key], depth + 1);
      }
    } else check(value === null || typeof value === 'boolean' || Number.isFinite(value));
    check(chars <= 262144);
  }
  visit(root, 0);
  const raw = JSON.stringify(root);
  check(Buffer.byteLength(raw) <= 262144);
  return raw;
}

function schema(value, depth = 0) {
  check(depth <= 8);
  object(value, ['type', 'description', 'properties', 'required', 'items', 'enum', 'additionalProperties']);
  check(['object', 'array', 'string', 'number', 'integer', 'boolean', 'null'].includes(value.type));
  if ('description' in value) string(value.description, 4096);
  if ('properties' in value) {
    const keys = Object.keys(object(value.properties));
    check(keys.length <= 64);
    for (const key of keys) schema(value.properties[string(key, 128)], depth + 1);
  }
  if ('items' in value) schema(value.items, depth + 1);
  if ('required' in value) array(value.required).forEach(item => string(item, 128));
  if ('enum' in value) array(value.enum).forEach(item => check(item === null || typeof item !== 'object'));
  if ('additionalProperties' in value) check(typeof value.additionalProperties === 'boolean');
}

export function request(context, options, maxTokens) {
  check(!options.reasoning || options.reasoning === 'off');
  check(!options.thinkingBudgets && !options.thinking);
  const tokens = options.maxTokens ?? maxTokens;
  check(Number.isInteger(tokens) && tokens > 0 && tokens <= maxTokens);
  const messages = [];
  const body = { messages, max_tokens: tokens };
  if (options.temperature !== undefined) {
    const t = options.temperature;
    check(Number.isFinite(t) && t >= 0 && t <= 2);
    body.temperature = t;
  }
  const pending = new Map();
  let chars = 0;
  function charge(text) {
    chars += string(text).length;
    check(chars <= 262144);
    return text;
  }
  if (context.systemPrompt) messages.push({ role: 'system', content: charge(context.systemPrompt) });
  for (const { role, content, toolCallId, toolName } of array(context.messages, 128)) {
    check(['user', 'assistant', 'toolResult'].includes(role));
    check(!pending.size || role === 'toolResult');
    const parts = typeof content === 'string' ? [{ type: 'text', text: content }] : array(content);
    const calls = [];
    let text = '';
    for (const part of parts) {
      if (part.type === 'text') text += charge(part.text);
      else {
        check(role === 'assistant' && part.type === 'toolCall' && calls.length < 32);
        const id = string(part.id, 128);
        check(id && !pending.has(id));
        pending.set(id, name(part.name));
        const args = charge(string(encode(object(part.arguments)), 32768));
        calls.push({ id, type: 'function', function: { name: part.name, arguments: args } });
      }
    }
    if (role === 'toolResult') {
      check(pending.get(toolCallId) === name(toolName));
      pending.delete(toolCallId);
      messages.push({ role: 'tool', content: text, name: toolName, tool_call_id: toolCallId });
    } else if (calls.length) messages.push({ role, content: text || null, tool_calls: calls });
    else messages.push({ role, content: text });
  }
  check(!pending.size && messages.length && messages.length <= 128);
  const tools = array(context.tools ?? [], 32);
  if (tools.length) body.tools = tools.map(({ name: id, description, parameters }) => ({
    type: 'function', function: { name: name(id), description: string(description, 4096), parameters },
  }));
  const raw = encode(body);
  for (const tool of tools) schema(tool.parameters);
  return raw;
}
