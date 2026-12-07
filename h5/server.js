const http = require('http');
const https = require('https');
const fs = require('fs');
const path = require('path');
const { URL } = require('url');

const PORT = Number(process.env.PORT || 8899);
const HTML_PATH = path.resolve(__dirname, '..', 'app', 'src', 'main', 'assets', 'index.html');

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

function fetchUpstream(targetUrl, redirects = 0) {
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

    const lib = parsed.protocol === 'https:' ? https : http;
    const req = lib.get(parsed, {
      headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36',
        'Referer': parsed.hostname.includes('sina') ? 'https://finance.sina.com.cn/' : 'https://quote.eastmoney.com/',
        'Accept': '*/*',
        'Cache-Control': 'no-cache',
        'Connection': 'close'
      },
      timeout: 10000
    }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume();
        const nextUrl = new URL(res.headers.location, parsed).toString();
        return resolve(fetchUpstream(nextUrl, redirects + 1));
      }
      const chunks = [];
      res.on('data', c => chunks.push(c));
      res.on('end', () => {
        const buf = Buffer.concat(chunks);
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

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url, `http://${req.headers.host || 'localhost'}`);

  if (reqUrl.pathname === '/' || reqUrl.pathname === '/index.html') {
    try {
      const html = fs.readFileSync(HTML_PATH, 'utf8');
      res.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-cache'
      });
      res.end(html);
    } catch (e) {
      res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Failed to load index.html: ' + e.message);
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
      const out = await fetchUpstream(target);
      res.writeHead(out.status, {
        'Content-Type': 'text/plain; charset=utf-8',
        'Cache-Control': 'no-store',
        'Access-Control-Allow-Origin': '*'
      });
      res.end(out.text);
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
  console.log(`H5 Server running at http://0.0.0.0:${PORT}`);
});
