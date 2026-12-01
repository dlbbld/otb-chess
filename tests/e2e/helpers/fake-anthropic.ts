import { createServer, IncomingMessage } from 'node:http';
import { once } from 'node:events';
import { AddressInfo } from 'node:net';

export const TEST_API_KEY = 'test-key-not-a-real-one';

/** A request as the server of the application sent it to the API. */
export interface ApiCall {
  path: string;
  /** Keep only the comparison so a test failure can never print a received credential. */
  usedTestKey: boolean;
  model: string;
  effort: string;
  /** The adviser's instructions and its documents. */
  system: string[];
  /** What changes with the question: the situation, the record, the conversation, the message. */
  user: string;
}

export interface Judgement {
  conduct: 'NONE' | 'MODERATE' | 'EXTREME' | 'GROSS' | 'REPORTABLE';
  scope: 'ANSWERED' | 'PARTLY' | 'DECLINED';
  text: string;
}

/** What the stand-in answers: a judgement, or an error of the API by its HTTP status. */
type ApiReply = Judgement | { error: number };
export type Responder = (call: ApiCall) => ApiReply | Promise<ApiReply>;

/** The visitor's message of a request, without its block. */
export function messageOf(call: ApiCall): string {
  return /<message>\n([\s\S]*)\n<\/message>/.exec(call.user)?.[1] ?? '';
}

async function bodyOf(request: IncomingMessage): Promise<string> {
  const chunks: Buffer[] = [];
  for await (const chunk of request) chunks.push(chunk as Buffer);
  return Buffer.concat(chunks).toString('utf8');
}

/**
 * A stand-in for the Anthropic API on this machine, for the tests of the advisers: the server of
 * the application sends its real requests here (ANTHROPIC_BASE_URL) and gets answers in the API's
 * format. No key, no cost - and what the model would be given can be read from `calls`.
 *
 * Unless a test says otherwise, every question is answered with "Answer to: <the message>".
 *
 * `tokens` is what every answer reports as read anew: with the prices of the default model a
 * million of them are four dollars, which lets a test reach a daily limit.
 */
export async function startFakeAnthropic(tokens = 1000) {
  const calls: ApiCall[] = [];
  let responder: Responder = call => ({ conduct: 'NONE', scope: 'ANSWERED', text: `Answer to: ${messageOf(call)}` });

  const server = createServer(async (request, response) => {
    const body = JSON.parse(await bodyOf(request) || '{}');
    const call: ApiCall = {
      path: request.url ?? '',
      usedTestKey: String(request.headers.authorization ?? request.headers['x-api-key'] ?? '').replace(/^Bearer /, '')
        === TEST_API_KEY,
      model: body.model,
      effort: body.output_config?.effort,
      system: (body.system ?? []).map((block: { text: string }) => block.text),
      user: typeof body.messages?.[0]?.content === 'string' ? body.messages[0].content
        : JSON.stringify(body.messages?.[0]?.content ?? ''),
    };
    calls.push(call);
    const answer = await responder(call);
    response.setHeader('Content-Type', 'application/json');
    if ('error' in answer) {
      response.statusCode = answer.error;
      response.end(JSON.stringify({ type: 'error', error: { type: 'api_error', message: 'test' } }));
      return;
    }
    response.end(JSON.stringify({
      id: 'msg_test', type: 'message', role: 'assistant', model: body.model,
      content: [{ type: 'text', text: JSON.stringify(answer) }],
      stop_reason: 'end_turn', stop_sequence: null,
      usage: { input_tokens: tokens, cache_creation_input_tokens: 0, cache_read_input_tokens: 0, output_tokens: 50 },
    }));
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');

  return {
    baseURL: `http://127.0.0.1:${(server.address() as AddressInfo).port}`,
    calls,
    /** The request for the newest question. */
    last(): ApiCall { return calls[calls.length - 1]; },
    respond(next: Responder) { responder = next; },
    async stop() { await new Promise<void>(resolve => server.close(() => resolve())); },
  };
}
