import { describe, expect, it } from "vitest";
import { sanearJson } from "../src/json-framing";

describe("framing JSON linear", () => {
  it("ignora candidato balanceado invalido antes do payload", () => {
    expect(sanearJson('Warning [System.Int32] agora [{"Id":1}] lixo')).toBe('[{"Id":1}]');
  });

  it("nao reinicia em cada abertura nao fechada", () => {
    const raw = "[".repeat(50_000);
    expect(sanearJson(raw)).toBe("[]");
  });

  it("respeita chaves dentro de strings", () => {
    expect(sanearJson('warn {"texto":"[x] {y}"} fim')).toBe('{"texto":"[x] {y}"}');
  });
});
