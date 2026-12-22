import { describe, expect, it } from "vitest";
import { sanearJson } from "../src/json-framing";
import { validarSelecao } from "../src/selection";

describe("entrada de veiculos", () => {
  it("canoniza a ordem e remove repeticoes", () => {
    const a = validarSelecao(new URLSearchParams("sppo=457,100,457&detro=1536:8:415t;1532:4:415T"));
    const b = validarSelecao(new URLSearchParams("detro=1532:4:415T;1536:8:415T&sppo=100,457"));
    expect(a.canonica).toBe(b.canonica);
  });

  it("rejeita mais de vinte linhas sem truncar silenciosamente", () => {
    const detro = Array.from({ length: 21 }, (_, i) => `1319:${i + 1}:L${i + 1}`).join(";");
    expect(() => validarSelecao(new URLSearchParams({ detro }))).toThrow(/maximo de 20/);
  });
});

describe("JSON defensivo", () => {
  it("ignora um colchete de warning antes do payload", () => {
    const raw = "Warning: Cannot convert [System.Int32] agora [{\"Id\":1}] lixo";
    expect(sanearJson(raw)).toBe('[{"Id":1}]');
  });
});
