// Preloaded into every Node test child. Loopback is allowed; external downloads fail immediately.
import net from 'node:net';
const connect = net.Socket.prototype.connect;
net.Socket.prototype.connect = function (...args) {
  const options = args[0];
  let host;
  if (Array.isArray(options)) host = options[0]?.host;
  else if (options && typeof options === 'object') host = options.host;
  else if (typeof args[1] === 'string') host = args[1];
  if (host && !['localhost', '127.0.0.1', '::1', '[::1]'].includes(host)) {
    throw new Error(`Offline installation attempted an external network connection: ${host}`);
  }
  return connect.apply(this, args);
};
process.stderr.write('OFFLINE TEST: Node external network connections blocked\n');
