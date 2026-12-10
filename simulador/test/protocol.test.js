'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const P = require('../lib/protocol');

const KEY = 'cambia-esta-clave-compartida-ti3v42';
const CMD = 'CMD;cid=app-a1b2c3d4-0f3a;seq=1;op=FAN;val=ON|79aba720537f61ba0a2121d4f39505784edff13e5ad8e1c29e527ea610990eb6';
const DATA = 'DATA;seq=1;t=24.0;h=55.0;fan=0;mode=AUTO;th=28.0;bat=50;int=5;buf=0|89ff4a59445f161ed92b863e203f036d63809747d9e438468f0b24bd180c46d8';
const STATUS = 'STATUS;state=ONLINE;boot=1;fw=1.0.0|9a27eadda6de3c01ee5ccd61f16d695ee8e4ff2b23be88315a3f71a93d47a36f';

test('vectores del firmware: construirTrama produce el HMAC esperado', () => {
  for (const t of [CMD, DATA, STATUS]) {
    const cuerpo = t.slice(0, t.lastIndexOf('|'));
    assert.equal(P.construirTrama(KEY, cuerpo), t);
  }
});

test('vectores del firmware: verificarTrama los acepta', () => {
  for (const t of [CMD, DATA, STATUS]) assert.equal(P.verificarTrama(KEY, t).ok, true);
});

test('HMAC invalido, clave distinta y trama sin hmac se rechazan', () => {
  assert.deepEqual(P.verificarTrama(KEY, CMD.replace('val=ON', 'val=OFF')), { ok: false, motivo: 'HMAC invalido' });
  assert.equal(P.verificarTrama('otra-clave', CMD).ok, false);
  assert.equal(P.verificarTrama(KEY, 'CMD;cid=a;seq=1;op=FAN;val=ON').motivo, 'formato (sin hmac)');
  assert.equal(P.verificarTrama(KEY, 'CMD;x|abc').motivo, 'formato (sin hmac)');
});

test('el HMAC es hex minuscula de 64 caracteres', () => {
  assert.match(P.hmacHex(KEY, 'x'), /^[0-9a-f]{64}$/);
});

test('formato %.1f como el firmware', () => {
  assert.equal(P.f1(24), '24.0');
  assert.equal(P.f1(30.5), '30.5');
  assert.equal(P.f1(24.1), '24.1');
});

test('interpretarCmd: comando valido y campos desconocidos ignorados', () => {
  assert.deepEqual(P.interpretarCmd('CMD;cid=app-1;seq=7;op=TH;val=30.5'), { cid: 'app-1', seq: 7, op: 'TH', val: '30.5' });
  assert.ok(P.interpretarCmd('CMD;cid=a;seq=1;op=FAN;val=ON;extra=1'));
});

test('interpretarCmd: rechaza faltantes, duplicados, cid/seq invalidos y excesos', () => {
  assert.equal(P.interpretarCmd('CMD;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=1;op=FAN'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;cid=b;seq=1;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('DATA;cid=a;seq=1;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a b;seq=1;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=-1;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=4294967296;op=FAN;val=ON'), null);
  assert.ok(P.interpretarCmd('CMD;cid=a;seq=4294967295;op=FAN;val=ON'));
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=1;op=ABCDEFGH;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=1;op=FAN;val=ABCDEFGHIJKLMNOP'), null);
  assert.equal(P.interpretarCmd('CMD;cid=' + 'a'.repeat(41) + ';seq=1;op=FAN;val=ON'), null);
  assert.equal(P.interpretarCmd('CMD;cid=a;seq=1;op=FAN;val'), null);
});

test('esDecimal y soloDigitos estrictos', () => {
  assert.equal(P.esDecimal('30.5'), 30.5);
  assert.equal(P.esDecimal('30'), 30);
  for (const x of ['', '.5', '5.', '1.2.3', '-3', '1e3', '+4', 'abc', '123456789', '.']) assert.equal(P.esDecimal(x), null, x);
  assert.equal(P.soloDigitos('12', 2), true);
  assert.equal(P.soloDigitos('123', 2), false);
  assert.equal(P.soloDigitos('', 2), false);
  assert.equal(P.soloDigitos('1a', 2), false);
});
