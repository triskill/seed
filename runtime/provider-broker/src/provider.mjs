import { check, encode, name, object, request, string } from './request.mjs';

const api = 'seed-broker-stream';
const id = 'fixture/text';
const maxTokens = 4096;
const cost = { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 };
const cancelled = Symbol('cancelled');

export function providerConfig(createStream, exchange) {
  return catalogProvider(createStream, [{ id, name: 'Synthetic text', contextWindow: 32768, maxTokens }],
    () => exchange, 'Seed broker fixture', 'fixture-only');
}

export function catalogProvider(createStream, catalog, exchangeFor, name, placeholder) {
  const approved = new Map(catalog.map(entry => [entry.id, entry.maxTokens]));
  return {
    name, api, baseUrl: 'offline', apiKey: placeholder,
    models: catalog.map(entry => ({ ...entry, reasoning: false, input: ['text'], cost })),
    streamSimple(model, context, options = {}) {
      const stream = createStream();
      void produce(stream, approved, exchangeFor, model, context, options);
      return stream;
    },
  };
}

async function produce(stream, approved, exchangeFor, model, context, options) {
  const id = model.id;
  const maxTokens = approved.get(id);
  const output = { role: 'assistant', content: [], api, provider: 'seed-broker', model: id,
    timestamp: Date.now(), stopReason: 'pending', usage: { ...cost, totalTokens: 0, cost: { ...cost, total: 0 } } };
  const controller = new AbortController();
  const abort = () => controller.abort();
  let timer;
  stream.push({ type: 'start', partial: output });
  try {
    check(model.provider === output.provider && maxTokens && model.api === api);
    const exchange = exchangeFor(id);
    const timeout = options.timeoutMs ?? 180000;
    check(Number.isSafeInteger(timeout) && timeout > 0);
    const duration = Math.min(timeout, 180000);
    const deadline = performance.now() + duration;
    const active = () => check(!controller.signal.aborted && performance.now() < deadline);
    options.signal?.throwIfAborted();
    options.signal?.addEventListener('abort', abort, { once: true });
    timer = setTimeout(abort, duration);
    const interrupted = new Promise(resolve => controller.signal.addEventListener('abort', resolve, { once: true }));
    const body = request(context, options, maxTokens);
    const response = decoder(stream, output, context.tools ?? []);
    active();
    const work = Promise.resolve().then(() => {
      active();
      return exchange(body, line => {
        // A late asynchronous emission must neither mutate a terminal stream nor throw
        // into a timer callback. Poison this exchange even if its producer keeps emitting.
        if (controller.signal.aborted) return;
        try { active(); response.accept(line); }
        catch (error) { controller.abort(error); }
      }, controller.signal);
    });
    await Promise.race([work, interrupted]);
    active();
    output.stopReason = response.finish();
    stream.push({ type: 'done', reason: output.stopReason, message: output });
  } catch {
    output.content = [];
    const aborted = options.signal?.aborted || controller.signal.reason === cancelled;
    output.stopReason = aborted ? 'aborted' : 'error';
    output.errorMessage = output.stopReason === 'aborted' ? 'Broker cancelled' : 'Broker request failed';
    stream.push({ type: 'error', reason: output.stopReason, error: output });
  } finally {
    clearTimeout(timer);
    options.signal?.removeEventListener('abort', abort);
    abort();
    stream.end();
  }
}

// Compare decimal coefficients and powers, accepting 1.2500 but never rounding a tool argument.
function decimal(raw) {
  const [mantissa, exponent = '0'] = raw.toLowerCase().split('e');
  const [whole, fraction = ''] = mantissa.split('.');
  const digits = (whole + fraction).replace(/^-?0*/, '');
  if (!digits) return '0';
  let end = digits.length;
  while (digits[end - 1] === '0') end--;
  return `${raw.startsWith('-') ? '-' : ''}${digits.slice(0, end)}e${Number(exponent) - fraction.length + digits.length - end}`;
}

// JSON.parse collapses repeated keys, including escaped equivalents. In valid JSON
// every colon outside strings denotes one member; none may disappear on re-encode.
function parseObject(raw) {
  const value = object(JSON.parse(raw, (_, value, context) => {
    if (typeof value === 'number') {
      check(Number.isFinite(value) && (!Number.isInteger(value) || Number.isSafeInteger(value)));
      check(decimal(context.source) === decimal(String(value)));
    }
    return value;
  }));
  const members = json => json.replace(/"(?:[^"\\]|\\.)*"/g, '').split(':').length;
  check(members(raw) === members(encode(value)));
  return value;
}

function decoder(stream, partial, tools) {
  let bytes = 0, frames = 0, reason, text;
  const calls = [];
  const push = (type, contentIndex, fields) => stream.push({ type, contentIndex, partial, ...fields });
  function endText() {
    if (text) push('text_end', 0, { content: text.text });
    text = undefined;
  }
  function accept(line) {
    check(!reason && ++frames <= 4096 && string(line, 262144).endsWith('\n'));
    bytes += Buffer.byteLength(line);
    check(bytes <= 1048576 && line.indexOf('\n') === line.length - 1);
    const event = parseObject(line);
    switch (event.type) {
      case 'text': {
        object(event, ['type', 'text']);
        check(!calls.length && string(event.text).length);
        if (!text) {
          text = { type: 'text', text: '' };
          partial.content.push(text);
          push('text_start', 0);
        }
        text.text = string(text.text + event.text);
        push('text_delta', 0, { delta: event.text });
        break;
      }
      case 'tool_delta': {
        object(event, ['type', 'index', 'id', 'name', 'arguments']);
        const index = event.index;
        check(Number.isInteger(index) && index >= 0 && index <= calls.length && index < 32);
        endText();
        const starting = !calls[index];
        if (starting) {
          const block = { type: 'toolCall', id: '', name: '', arguments: {} };
          const position = partial.content.push(block) - 1;
          calls.push({ block, position, json: '' });
        }
        const call = calls[index];
        if ('id' in event) call.block.id = string(call.block.id + string(event.id, 128), 128);
        if ('name' in event) call.block.name = string(call.block.name + string(event.name, 64), 64);
        if (starting) push('toolcall_start', call.position);
        if ('arguments' in event) {
          call.json = string(call.json + string(event.arguments, 32768), 32768);
          if (call.json.trimEnd().endsWith('}')) {
            try { call.block.arguments = parseObject(call.json); }
            catch (error) { if (!(error instanceof SyntaxError)) throw error; } // nested object fragment
          }
          push('toolcall_delta', call.position, { delta: event.arguments });
        }
        break;
      }
      case 'usage': {
        object(event, ['type', 'input_tokens', 'output_tokens', 'total_tokens']);
        const { input_tokens: input, output_tokens: output, total_tokens: totalTokens } = event;
        check([input, output, totalTokens].every(n => Number.isInteger(n) && n >= 0 && n <= 8388608));
        Object.assign(partial.usage, { input, output, totalTokens });
        break;
      }
      case 'success':
        object(event, ['type', 'finish_reason']);
        reason = event.finish_reason;
        check(['stop', 'length', 'tool_calls'].includes(reason));
        break;
      case 'error':
        object(event, ['type', 'code']);
        if (event.code === 'CANCELLED') throw cancelled;
        check(['REJECTED', 'UPSTREAM_FAILURE'].includes(event.code));
        throw new Error('Broker failure');
      default: throw new Error('Invalid event');
    }
  }
  function finish() {
    check(reason && (reason === 'tool_calls') === Boolean(calls.length));
    endText();
    const ids = new Set();
    for (const { block, json } of calls) {
      check(block.id && !ids.has(block.id));
      ids.add(block.id);
      check(tools.some(tool => tool.name === name(block.name)));
      block.arguments = parseObject(json);
      // Compact numbers can expand on replay. Reject before Pi can act on toolcall_end.
      string(encode(block.arguments), 32768);
    }
    for (const { block, position } of calls) push('toolcall_end', position, { toolCall: block });
    return calls.length ? 'toolUse' : reason;
  }
  return { accept, finish };
}
