/** The relay's promises to the apps, checked against the real worker run by `wrangler dev`. */
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdtempSync, readdirSync, rmSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { after, before, test } from 'node:test';
import { fileURLToPath } from 'node:url';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const freePort = () =>
  new Promise((resolve) => {
    const server = createServer().listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });

async function startRelay(vars = []) {
  const port = await freePort();
  const inspector = await freePort();
  const state = mkdtempSync(join(tmpdir(), 'samlist-relay-test-'));
  const child = spawn(
    fileURLToPath(new URL('../node_modules/.bin/wrangler', import.meta.url)),
    ['dev', '--port', `${port}`, '--ip', '127.0.0.1', '--inspector-port', `${inspector}`, '--persist-to', state, ...vars.flatMap((v) => ['--var', v])],
    { cwd: fileURLToPath(new URL('..', import.meta.url)), detached: true, stdio: 'ignore', env: { ...process.env, WRANGLER_SEND_METRICS: 'false' } }
  );
  const url = `http://127.0.0.1:${port}`;
  for (let i = 0; i < 120; i++) {
    if (await fetch(`${url}/health`).then((r) => r.ok, () => false)) break;
    await sleep(250);
  }
  return {
    url,
    state,
    stop: async () => {
      const gone = new Promise((resolve) => child.once('exit', resolve));
      process.kill(-child.pid, 'SIGTERM');
      await gone;
      rmSync(state, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
    },
  };
}

let relay;
before(async () => {
  relay = await startRelay();
});
after(() => relay.stop());

const token = () => randomBytes(24).toString('base64url');
const cipher = (bytes = 60) => ({ iv: randomBytes(12).toString('base64'), ct: randomBytes(bytes).toString('base64') });

/** One shared list, with the tokens its owner and guests would have. */
function room(base = relay) {
  const id = token();
  const owner = token();
  const write = token();
  const call = (method, { body, headers = {}, ...tokens } = {}) =>
    fetch(`${base.url}/share/${id}`, {
      method,
      headers: {
        'Content-Type': 'application/json',
        ...((tokens.owner ?? owner) && { 'X-Owner-Token': tokens.owner ?? owner }),
        ...((tokens.write ?? write) && { 'X-Write-Token': tokens.write ?? write }),
        ...headers,
      },
      body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
    });
  return { id, call };
}

/** A connected app, with everything it has been told so far. */
async function connect(roomKey, query, base = relay) {
  const socket = new WebSocket(`${base.url.replace('http', 'ws')}/room/${roomKey}?${new URLSearchParams(query)}`);
  const seen = [];
  let closed = null;
  socket.onmessage = (e) => seen.push(JSON.parse(e.data));
  socket.onclose = (e) => (closed = e.code);
  await new Promise((resolve, reject) => {
    socket.onopen = resolve;
    socket.onerror = () => reject(new Error('could not connect'));
  });
  const waitFor = async (what, matches) => {
    for (let i = 0; i < 100; i++) {
      const hit = seen.find(matches);
      if (hit) return hit;
      await sleep(50);
    }
    assert.fail(`never received: ${what}. Got ${JSON.stringify(seen)}`);
  };
  return {
    seen,
    waitFor,
    send: (message) => socket.send(typeof message === 'string' ? message : JSON.stringify(message)),
    close: () => socket.close(),
    /** The relay has ended the connection (the last goodbye on the wire can take a while) */
    waitUntilClosing: async () => {
      for (let i = 0; i < 100 && socket.readyState < WebSocket.CLOSING; i++) await sleep(50);
      assert.ok(socket.readyState >= WebSocket.CLOSING);
    },
    closedWith: async () => {
      for (let i = 0; i < 100 && closed === null; i++) await sleep(50);
      return closed;
    },
  };
}

test('a shared list is stored, read, changed and stopped', async () => {
  const list = room();
  const first = cipher();
  const created = await list.call('POST', { body: first });
  assert.equal(created.status, 201);
  assert.equal((await created.json()).version, 1);

  const read = await (await list.call('GET')).json();
  assert.deepEqual([read.iv, read.ct, read.version], [first.iv, first.ct, 1]);

  const second = cipher();
  assert.equal((await (await list.call('PUT', { body: { ...second, baseVersion: 1 } })).json()).version, 2);
  assert.equal((await (await list.call('GET')).json()).ct, second.ct);

  assert.equal((await list.call('DELETE')).status, 200);
  assert.equal((await list.call('GET')).status, 404);
  assert.equal((await list.call('PUT', { body: cipher() })).status, 404);
  assert.deepEqual(await (await list.call('DELETE')).json(), { revoked: true, alreadyGone: true });
});

test('a change made on an old version is refused and changes nothing', async () => {
  const list = room();
  await list.call('POST', { body: cipher() });
  const mine = cipher();
  await list.call('PUT', { body: { ...mine, baseVersion: 1 } });
  const late = await list.call('PUT', { body: { ...cipher(), baseVersion: 1 } });
  assert.equal(late.status, 409);
  assert.equal((await late.json()).version, 2);
  assert.equal((await (await list.call('GET')).json()).ct, mine.ct);
});

test('of many changes to the same version at once, exactly one wins', async () => {
  const list = room();
  await list.call('POST', { body: cipher() });
  const answers = await Promise.all(Array.from({ length: 12 }, () => list.call('PUT', { body: { ...cipher(), baseVersion: 1 } })));
  assert.equal(answers.filter((a) => a.status === 200).length, 1);
  assert.equal(answers.filter((a) => a.status === 409).length, 11);
});

test('without the right tokens nobody can change, take over or stop a list', async () => {
  const list = room();
  const original = cipher();
  await list.call('POST', { body: original });
  assert.equal((await list.call('PUT', { body: cipher(), write: token() })).status, 403);
  assert.equal((await list.call('PUT', { body: cipher(), write: 'short' })).status, 403);
  assert.equal((await list.call('POST', { body: cipher(), owner: token() })).status, 409);
  assert.equal((await list.call('DELETE', { owner: token() })).status, 403);
  assert.equal((await list.call('DELETE', { owner: 'short' })).status, 403);
  assert.equal((await (await list.call('GET')).json()).ct, original.ct);
});

test('anything that is not encrypted list data is refused', async () => {
  const list = room();
  for (const body of ['not json', '{}', { iv: 'x', ct: 'y' }, { ...cipher(), ct: 'Milk, eggs and other readable text!' }]) {
    assert.equal((await list.call('POST', { body })).status, 400, JSON.stringify(body));
  }
  assert.equal((await list.call('POST', { body: cipher(300_000) })).status, 413);
  assert.equal((await list.call('PATCH', { body: cipher() })).status, 405);
  assert.equal((await list.call('GET')).status, 404);
});

test('only our own sites may use the relay from a browser; apps send no origin', async () => {
  const list = room();
  await list.call('POST', { body: cipher() });
  const from = async (origin) => (await list.call('GET', { headers: { Origin: origin } })).status;
  assert.equal(await from('https://samlist.app'), 200);
  assert.equal(await from('https://staging.samlist.app'), 200);
  assert.equal(await from('https://main.samlist.pages.dev'), 200);
  for (const other of ['https://example.com', 'https://samlist.app.example.com', 'https://x.samlist.pages.dev.example.com', 'http://samlist.app', 'null']) {
    assert.equal(await from(other), 403, other);
  }
  assert.equal((await fetch(`${relay.url}/share/short`)).status, 404);
  assert.equal((await fetch(`${relay.url}/room/${list.id}`)).status, 426);
});

test('people with a shared list open hear about changes, except their own, and when sharing stops', async () => {
  const list = room();
  await list.call('POST', { body: cipher() });
  const anna = await connect(`s_${list.id}`, { name: 'Anna', clientId: 'anna' });
  const bo = await connect(`s_${list.id}`, { name: 'Bo', clientId: 'bo' });
  await list.call('PUT', { body: { ...cipher(), baseVersion: 1, clientId: 'anna', by: 'Anna' } });
  const heard = await bo.waitFor('snapshot_updated', (m) => m.type === 'snapshot_updated');
  assert.deepEqual([heard.version, heard.by], [2, 'Anna']);
  await list.call('DELETE');
  await anna.waitFor('revoked', (m) => m.type === 'revoked');
  await bo.waitFor('revoked', (m) => m.type === 'revoked');
  assert.equal(anna.seen.some((m) => m.type === 'snapshot_updated'), false);
  await bo.waitUntilClosing();
});

test('live: who is here, encrypted changes passed on, and missed ones replayed after a lost connection', async () => {
  const key = token();
  const anna = await connect(key, { name: 'Anna', clientId: 'anna' });
  const bo = await connect(key, { name: 'Bo', clientId: 'bo' });
  await anna.waitFor('Bo joined', (m) => m.type === 'peers' && m.peers.some((p) => p.name === 'Bo'));
  bo.send({ type: 'presence', name: 'Bo', editing: true, focusIndex: 2 });
  await anna.waitFor('Bo edits row 2', (m) => m.type === 'peers' && m.peers.some((p) => p.editing && p.focusIndex === 2));

  const first = cipher();
  anna.send({ type: 'op', ...first });
  const got = await bo.waitFor('first change', (m) => m.type === 'op');
  assert.deepEqual([got.ct, got.by], [first.ct, 'Anna']);
  assert.equal((await anna.waitFor('ack', (m) => m.type === 'ack')).seq, got.seq);

  bo.close();
  await anna.waitFor('Bo left', (m) => m.type === 'peers' && m.peers.length === 0 && anna.seen.indexOf(m) > 1);
  const missed = cipher();
  anna.send({ type: 'op', ...missed });
  await anna.waitFor('second ack', (m) => m.type === 'ack' && m.seq > got.seq);
  const back = await connect(key, { name: 'Bo', clientId: 'bo', sinceSeq: `${got.seq}` });
  const replayed = await back.waitFor('the missed change', (m) => m.type === 'op');
  assert.deepEqual([replayed.ct, replayed.replay], [missed.ct, true]);
  assert.equal(back.seen.filter((m) => m.type === 'op').length, 1);

  // Away for longer than the relay remembers: told to fetch the list again rather than given half of it
  const longAway = await connect(key, { name: 'Cy', clientId: 'cy', sinceSeq: '1' });
  await longAway.waitFor('resync_needed', (m) => m.type === 'resync_needed');
  for (const p of [anna, back, longAway]) p.close();
});

test('live: rubbish is ignored and flooding ends the connection', async () => {
  const key = token();
  const anna = await connect(key, { name: 'Anna', clientId: 'anna' });
  const bo = await connect(key, { name: 'Bo', clientId: 'bo' });
  for (const bad of ['nope', '[]', 'null', { type: 'op', iv: 'a', ct: 'b' }, { type: 'op' }, { type: 'unknown' }]) anna.send(bad);
  const good = cipher();
  anna.send({ type: 'op', ...good });
  assert.equal((await bo.waitFor('the good one', (m) => m.type === 'op')).ct, good.ct);
  for (let i = 0; i < 60; i++) anna.send({ type: 'presence', name: 'Anna' });
  assert.equal(await anna.closedWith(), 1008);
  bo.close();
});

test('a list nobody uses is deleted when its time is up, one in use stays', async () => {
  const quick = await startRelay(['SHARE_TTL_MS:3000']);
  try {
    const unused = room(quick);
    const used = room(quick);
    await unused.call('POST', { body: cipher() });
    await used.call('POST', { body: cipher() });
    for (let i = 0; i < 5; i++) {
      await sleep(1200);
      assert.equal((await used.call('GET')).status, 200);
    }
    // Look in the storage itself: asking the relay would delete an old copy by itself
    const folder = join(quick.state, 'v3', 'do', 'samlist-sync-NoteRoom');
    let stored = 0;
    for (const file of readdirSync(folder).filter((f) => f.endsWith('.sqlite') && f !== 'metadata.sqlite')) {
      const db = new DatabaseSync(join(folder, file), { readOnly: true });
      const has = db.prepare("SELECT 1 FROM sqlite_master WHERE name = 'shared_snapshot'").get();
      if (has) stored += Number(db.prepare('SELECT count(*) AS n FROM shared_snapshot').get().n);
      db.close();
    }
    assert.equal(stored, 1);
  } finally {
    await quick.stop();
  }
});
