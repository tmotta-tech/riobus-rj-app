import { describe, expect, it } from "vitest";
import { chavesLimiteCliente, redeDoCliente, validarSelecao } from "../src/selection";

describe("limite por instalacao", () => {
  it("isola duas instalacoes na mesma rota", () => {
    const a = new Request("https://worker/veiculos", {
      headers: { "X-RioBus-Client": "123e4567-e89b-42d3-a456-426614174000" }
    });
    const b = new Request("https://worker/veiculos", {
      headers: { "X-RioBus-Client": "123e4567-e89b-42d3-a456-426614174001" }
    });

    expect(chavesLimiteCliente(a)[0]).not.toBe(chavesLimiteCliente(b)[0]);
  });

  it("sortear o id de instalacao nao escapa do balde por IP", () => {
    const ip = { "CF-Connecting-IP": "203.0.113.7" };
    const a = new Request("https://worker/veiculos", {
      headers: { ...ip, "X-RioBus-Client": "123e4567-e89b-42d3-a456-426614174000" }
    });
    const b = new Request("https://worker/veiculos", {
      headers: { ...ip, "X-RioBus-Client": "123e4567-e89b-42d3-a456-426614174001" }
    });

    expect(chavesLimiteCliente(a)).toContain("/veiculos:ip:203.0.113.7");
    expect(chavesLimiteCliente(b)).toContain("/veiculos:ip:203.0.113.7");
  });

  it("cabecalho ausente ou invalido usa so o balde do IP, nao um balde global", () => {
    expect(chavesLimiteCliente(new Request("https://worker/veiculos", {
      headers: { "CF-Connecting-IP": "203.0.113.7" }
    }))).toEqual(["/veiculos:ip:203.0.113.7"]);
    expect(chavesLimiteCliente(new Request("https://worker/veiculos", {
      headers: { "CF-Connecting-IP": "198.51.100.2", "X-RioBus-Client": "x" }
    }))).toEqual(["/veiculos:ip:198.51.100.2"]);
  });
});

describe("rede do cliente", () => {
  const rede = (ip?: string) => redeDoCliente(new Request("https://worker/", { headers: ip ? { "CF-Connecting-IP": ip } : {} }));

  it("IPv4 conta o endereco inteiro", () => {
    expect(rede("203.0.113.7")).toBe("203.0.113.7");
    expect(rede("::ffff:203.0.113.7")).toBe("203.0.113.7");
    expect(rede()).toBe("sem-ip");
  });

  it("trocar de endereco dentro do mesmo /64 nao escapa do limite", () => {
    const esperado = "2804:14d:5c80:8a00::/64";
    expect(rede("2804:14d:5c80:8a00:1:2:3:4")).toBe(esperado);
    expect(rede("2804:014D:5c80:8a00::9")).toBe(esperado);
    expect(rede("2804:14d:5c80:8a01::9")).not.toBe(esperado);
    expect(rede("2804::1")).toBe("2804:0:0:0::/64");
  });
});

describe("validacao de codigos", () => {
  it("rejeita SPPO e BRT fora do alfabeto permitido", () => {
    expect(() => validarSelecao(new URLSearchParams("sppo=100%0D%0AX-Test:1"))).toThrow(/SPPO inválido/);
    expect(() => validarSelecao(new URLSearchParams(`brt=${"A".repeat(25)}`))).toThrow(/BRT inválido/);
  });
});
