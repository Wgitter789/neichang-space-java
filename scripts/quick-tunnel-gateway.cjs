const http = require('node:http');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { createHash, createHmac, timingSafeEqual } = require('node:crypto');

const [, , gatewayPort, appPort] = process.argv;
const password = process.env.NEICHANG_TUNNEL_PASSWORD;
const accessPath = '/__tunnel/access';
const cookieName = '__Host-neichang_tunnel';
const logo = readFileSync(join(__dirname, '../frontend/public/brand/libflow.svg'));
if (!password || password.length < 24) throw new Error('Missing tunnel access password');
const session = createHmac('sha256', password).update(cookieName).digest('hex');
const rememberLocation = "if (!document.getElementById('next').value) document.getElementById('next').value = location.pathname + location.search + location.hash;";
const scriptHash = createHash('sha256').update(rememberLocation).digest('base64');

function matches(value, expected) {
  const actual = Buffer.from(value ?? '');
  const correct = Buffer.from(expected);
  return actual.length === correct.length && timingSafeEqual(actual, correct);
}

function apiError(response, status, code, message) {
  response.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
  });
  response.end(JSON.stringify({ code, message, data: null }));
}

function deny(response, status = 401, next = '') {
  const nextValue = next.replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;');
  response.writeHead(status, {
    'Content-Type': 'text/html; charset=utf-8',
    'Cache-Control': 'no-store',
    'Content-Security-Policy': `default-src 'none'; img-src 'self'; script-src 'sha256-${scriptHash}'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`,
    'Referrer-Policy': 'no-referrer',
  });
  response.end(`<!doctype html><html lang="zh-CN"><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Libflow · 外网访问</title>
    <link rel="icon" type="image/svg+xml" href="/__tunnel/brand.svg">
    <style>body{font:1rem system-ui,sans-serif;margin:4rem auto;padding:0 1rem;max-width:26rem}
    label,input,button{display:block;margin:.75rem 0;font:inherit}input,button{padding:.5rem}.brand-logo{display:block;width:224px;height:180px;max-width:100%;margin:0 auto 1.5rem}</style>
    <img class="brand-logo" src="/__tunnel/brand.svg#full" alt="Libflow" width="224" height="180">
    <h1>Libflow</h1><form method="post" action="${accessPath}">
    ${status === 403 ? '<p>访问口令有误，请重试。</p>' : ''}
    <input id="next" name="next" type="hidden" value="${nextValue}">
    <label for="password">外网访问口令</label>
    <input id="password" name="password" type="password" autocomplete="current-password" required>
    <button type="submit">进入网站</button></form><script>${rememberLocation}</script></html>`);
}

function access(request, response) {
  if (request.headers['content-type']?.split(';', 1)[0] !== 'application/x-www-form-urlencoded') {
    response.writeHead(415, { 'Cache-Control': 'no-store' }).end();
    return;
  }
  let body = '';
  request.setEncoding('utf8');
  request.on('data', (chunk) => {
    body += chunk;
    if (body.length > 8192) request.destroy();
  });
  request.on('end', () => {
    const form = new URLSearchParams(body);
    const requested = form.get('next') ?? '/';
    const next = requested.startsWith('/') && !requested.startsWith('//') &&
      !/[^\x21-\x7e]|\\/.test(requested) &&
      requested !== accessPath ? requested : '/';
    if (!matches(form.get('password'), password)) {
      deny(response, 403, next);
      return;
    }
    response.writeHead(303, {
      Location: next,
      'Set-Cookie': `${cookieName}=${session}; Path=/; Secure; HttpOnly; SameSite=Lax`,
      'Cache-Control': 'no-store',
    }).end();
  });
}

function endToEndHeaders(incoming) {
  const headers = { ...incoming };
  for (const name of (headers.connection ?? '').toLowerCase().split(',')) delete headers[name.trim()];
  for (const name of ['connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
    'proxy-connection', 'te', 'trailer', 'transfer-encoding', 'upgrade']) delete headers[name];
  return headers;
}

const server = http.createServer((request, response) => {
  request.on('error', () => response.destroy());
  if ((request.method === 'GET' || request.method === 'HEAD') && request.url === '/__tunnel/brand.svg') {
    response.writeHead(200, { 'Content-Type': 'image/svg+xml', 'Content-Length': logo.length,
      'Cache-Control': 'public, max-age=86400', 'X-Content-Type-Options': 'nosniff' });
    response.end(request.method === 'HEAD' ? undefined : logo);
    return;
  }
  if (request.method === 'POST' && request.url === accessPath) {
    access(request, response);
    return;
  }
  const cookies = (request.headers.cookie ?? '').split(';').map((part) => part.trim());
  const gateCookie = cookies.find((part) => part.startsWith(`${cookieName}=`));
  const isApi = request.url.startsWith('/api/');
  if (!matches(gateCookie?.slice(cookieName.length + 1), session)) {
    if (isApi) apiError(response, 401, 'TUNNEL_ACCESS_REQUIRED', '请刷新页面并重新输入外网访问口令。');
    else deny(response);
    return;
  }
  const headers = endToEndHeaders(request.headers);
  headers.host = `127.0.0.1:${appPort}`;
  const remainingCookies = cookies.filter((part) => part && !part.startsWith(`${cookieName}=`));
  if (remainingCookies.length) headers.cookie = remainingCookies.join('; ');
  else delete headers.cookie;

  const upstream = http.request({ hostname: '127.0.0.1', port: appPort,
    method: request.method, path: request.url, headers }, (reply) => {
    response.writeHead(reply.statusCode, { ...endToEndHeaders(reply.headers), 'cache-control': 'private, no-store' });
    reply.on('error', () => response.destroy());
    reply.pipe(response);
  });
  upstream.on('error', () => {
    if (response.headersSent) response.destroy();
    else if (isApi) apiError(response, 502, 'TUNNEL_UPSTREAM_UNAVAILABLE', '服务暂时无法连接，请稍后重试。');
    else response.writeHead(502, { 'Cache-Control': 'no-store' }).end('Java application is unavailable.');
  });
  response.on('close', () => upstream.destroy());
  request.pipe(upstream);
});

server.listen(Number(gatewayPort), '127.0.0.1');
