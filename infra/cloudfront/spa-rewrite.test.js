'use strict'
const test = require('node:test')
const assert = require('node:assert')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')

// A CloudFront Function is a bare script defining handler(event), not a module: load it the way CloudFront does.
const code = fs.readFileSync(path.join(__dirname, 'spa-rewrite.js'), 'utf8')
const sandbox = {}
vm.createContext(sandbox)
vm.runInContext(code, sandbox)

function rewrite(uri) {
  return sandbox.handler({ request: { uri } }).uri
}

test('the root is served as the SPA entry point', () => assert.strictEqual(rewrite('/'), '/index.html'))
test('a client-side route falls back to index.html', () => assert.strictEqual(rewrite('/login'), '/index.html'))
test('a deep link falls back to index.html', () => assert.strictEqual(rewrite('/some/deep/link'), '/index.html'))
test('a route with a trailing slash falls back to index.html', () => assert.strictEqual(rewrite('/login/'), '/index.html'))
test('a hashed asset is left alone', () => assert.strictEqual(rewrite('/assets/index-abc123.js'), '/assets/index-abc123.js'))
test('a root-level file is left alone', () => assert.strictEqual(rewrite('/favicon.svg'), '/favicon.svg'))
test('index.html itself is left alone', () => assert.strictEqual(rewrite('/index.html'), '/index.html'))
