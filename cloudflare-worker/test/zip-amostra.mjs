export function crc32(bytes) {
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
  }
  return (crc ^ 0xffffffff) >>> 0;
}

export function put16(bytes, offset, value) {
  bytes[offset] = value & 0xff;
  bytes[offset + 1] = (value >>> 8) & 0xff;
}

export function put32(bytes, offset, value) {
  bytes[offset] = value & 0xff;
  bytes[offset + 1] = (value >>> 8) & 0xff;
  bytes[offset + 2] = (value >>> 16) & 0xff;
  bytes[offset + 3] = (value >>> 24) & 0xff;
}

export const concat = (parts) => {
  const result = new Uint8Array(parts.reduce((size, part) => size + part.byteLength, 0));
  let offset = 0;
  for (const part of parts) {
    result.set(part, offset);
    offset += part.byteLength;
  }
  return result;
};

/** Build a tiny deterministic ZIP with stored entries; no archive dependency. */
export function zip(files) {
  const encoder = new TextEncoder();
  const local = [];
  const central = [];
  let offset = 0;
  for (const name of Object.keys(files).sort()) {
    const nameBytes = encoder.encode(name);
    const content = typeof files[name] === "string" ? encoder.encode(files[name]) : files[name];
    const checksum = crc32(content);
    const header = new Uint8Array(30 + nameBytes.length);
    put32(header, 0, 0x04034b50);
    put16(header, 4, 20);
    put16(header, 6, 0x800);
    put16(header, 8, 0);
    put32(header, 14, checksum);
    put32(header, 18, content.byteLength);
    put32(header, 22, content.byteLength);
    put16(header, 26, nameBytes.length);
    header.set(nameBytes, 30);
    local.push(header, content);

    const record = new Uint8Array(46 + nameBytes.length);
    put32(record, 0, 0x02014b50);
    put16(record, 4, 20);
    put16(record, 6, 20);
    put16(record, 8, 0x800);
    put16(record, 10, 0);
    put32(record, 16, checksum);
    put32(record, 20, content.byteLength);
    put32(record, 24, content.byteLength);
    put16(record, 28, nameBytes.length);
    put32(record, 42, offset);
    record.set(nameBytes, 46);
    central.push(record);
    offset += header.byteLength + content.byteLength;
  }
  const centralBytes = concat(central);
  const end = new Uint8Array(22);
  put32(end, 0, 0x06054b50);
  put16(end, 8, central.length);
  put16(end, 10, central.length);
  put32(end, 12, centralBytes.byteLength);
  put32(end, 16, offset);
  return concat([...local, centralBytes, end]);
}
