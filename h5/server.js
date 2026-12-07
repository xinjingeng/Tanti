const http = require('http');
const https = require('https');
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const { URL } = require('url');

const PORT = Number(process.env.PORT || 8899);
const HTML_PATH = path.resolve(__dirname, '..', 'app', 'src', 'main', 'assets', 'index.html');

// Preload & pre-gzip index.html in memory for instant (<5ms) serving
let cachedHtmlRaw = fs.readFileSync(HTML_PATH);
let cachedHtmlGz = zlib.gzipSync(cachedHtmlRaw, { level: 6 });

// Persistent Keep-Alive agents eliminate repeated TCP+TLS handshakes across Pacific
const keepAliveHttps = new https.Agent({ keepAlive: true, maxSockets: 48, keepAliveMsecs: 30000 });
const keepAliveHttp = new http.Agent({ keepAlive: true, maxSockets: 48, keepAliveMsecs: 30000 });

// Micro-cache + in-flight request deduplication
const respCache = new Map(); // key -> { status, text, gz, exp }
const inFlight = new Map();  // key -> Promise

const ALLOWED_HOSTS = [
  'eastmoney.com',
  'gtimg.cn',
  'qq.com',
  'sina.com.cn'
];

function isAllowedHost(hostname) {
  const h = String(hostname || '').toLowerCase();
  return ALLOWED_HOSTS.some(d => h === d || h.endsWith('.' + d));
}

function getCacheTtlMs(targetUrl) {
  if (targetUrl.includes('fqkline') || targetUrl.includes('kline') || targetUrl.includes('RPT_')) return 15000;
  if (targetUrl.includes('suggest/get')) return 30000;
  if (targetUrl.includes('getTopicZT') || targetUrl.includes('getTopicZB') || targetUrl.includes('getTopicDT')) return 4000;
  return 2000; // Live quotes & intraday ticks: 2s micro-cache
}

function fetchUpstreamRaw(targetUrl, redirects = 0) {
  return new Promise((resolve, reject) => {
    if (redirects > 3) return reject(new Error('Too many redirects'));
    let parsed;
    try {
      parsed = new URL(targetUrl);
    } catch (e) {
      return reject(new Error('Invalid URL'));
    }
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
      return reject(new Error('Unsupported protocol'));
    }
    if (!isAllowedHost(parsed.hostname)) {
      return reject(new Error('Host not allowed: ' + parsed.hostname));
    }

    const isPush2 = parsed.hostname.endsWith('push2.eastmoney.com');
    const lib = parsed.protocol === 'https:' ? https : http;
    const agent = isPush2 ? false : (parsed.protocol === 'https:' ? keepAliveHttps : keepAliveHttp);

    const req = lib.get(parsed, {
      agent,
      headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36',
        'Referer': parsed.hostname.includes('sina') ? 'https://finance.sina.com.cn/' : 'https://quote.eastmoney.com/',
        'Accept': '*/*',
        'Accept-Encoding': 'gzip, deflate',
        'Connection': isPush2 ? 'close' : 'keep-alive'
      },
      timeout: isPush2 ? 4500 : 8000
    }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume();
        const nextUrl = new URL(res.headers.location, parsed).toString();
        return resolve(fetchUpstreamRaw(nextUrl, redirects + 1));
      }
      const chunks = [];
      res.on('data', c => chunks.push(c));
      res.on('end', () => {
        let buf = Buffer.concat(chunks);
        const enc = String(res.headers['content-encoding'] || '').toLowerCase();
        try {
          if (enc.includes('gzip')) buf = zlib.gunzipSync(buf);
          else if (enc.includes('deflate')) buf = zlib.inflateSync(buf);
        } catch (e) {}

        const ct = String(res.headers['content-type'] || '').toLowerCase();
        const isGbk = ct.includes('gbk') || ct.includes('gb2312') || parsed.hostname.includes('qt.gtimg.cn');
        let text;
        try {
          text = new TextDecoder(isGbk ? 'gbk' : 'utf-8').decode(buf);
        } catch (e) {
          text = buf.toString('utf8');
        }
        resolve({ status: res.statusCode || 200, text });
      });
    });

    req.on('timeout', () => { req.destroy(new Error('Timeout')); });
    req.on('error', reject);
  });
}

async function fetchUpstreamCached(targetUrl) {
  // Strip client cache-buster _t when keying server micro-cache
  const cacheKey = targetUrl.replace(/[?&]_t=\d+/g, '');
  const now = Date.now();
  const hit = respCache.get(cacheKey);
  if (hit && hit.exp > now) return hit;

  if (inFlight.has(cacheKey)) return inFlight.get(cacheKey);

  const p = fetchUpstreamRaw(targetUrl).then(out => {
    const rawBuf = Buffer.from(out.text, 'utf8');
    const gz = rawBuf.length > 512 ? zlib.gzipSync(rawBuf, { level: 4 }) : null;
    const entry = { status: out.status, rawBuf, gz, exp: Date.now() + getCacheTtlMs(cacheKey) };
    if (out.status >= 200 && out.status < 300) {
      respCache.set(cacheKey, entry);
      if (respCache.size > 300) {
        const firstKey = respCache.keys().next().value;
        respCache.delete(firstKey);
      }
    }
    inFlight.delete(cacheKey);
    return entry;
  }).catch(err => {
    inFlight.delete(cacheKey);
    throw err;
  });

  inFlight.set(cacheKey, p);
  return p;
}

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const acceptGzip = String(req.headers['accept-encoding'] || '').includes('gzip');

  if (reqUrl.pathname === '/' || reqUrl.pathname === '/index.html') {
    const headers = {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-cache'
    };
    if (acceptGzip) {
      headers['Content-Encoding'] = 'gzip';
      res.writeHead(200, headers);
      res.end(cachedHtmlGz);
    } else {
      res.writeHead(200, headers);
      res.end(cachedHtmlRaw);
    }
    return;
  }

  if (reqUrl.pathname === '/api/proxy') {
    const target = reqUrl.searchParams.get('url');
    if (!target) {
      res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ error: 'Missing url parameter' }));
      return;
    }
    try {
      const entry = await fetchUpstreamCached(target);
      const headers = {
        'Content-Type': 'text/plain; charset=utf-8',
        'Cache-Control': 'no-store',
        'Access-Control-Allow-Origin': '*'
      };
      if (acceptGzip && entry.gz) {
        headers['Content-Encoding'] = 'gzip';
        res.writeHead(entry.status, headers);
        res.end(entry.gz);
      } else {
        res.writeHead(entry.status, headers);
        res.end(entry.rawBuf);
      }
    } catch (e) {
      res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ error: e.message }));
    }
    return;
  }

  if (reqUrl.pathname === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true }));
    return;
  }

  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end('Not Found');
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`Tanti H5 Server running at http://0.0.0.0:${PORT} (gzip=${cachedHtmlGz.length}B)`);
});
