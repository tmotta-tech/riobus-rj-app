import { describe, expect, it } from "vitest";
import type { PosicaoGtfsRt } from "../src/gtfs-rt";
import { agruparGtfsRt, lerGtfsRtAgrupado } from "../src/gtfs-rt-agrupado";

const posicao = (prefixo: string, routeId: string, extra: Partial<PosicaoGtfsRt> = {}): PosicaoGtfsRt => ({
  prefixo, routeId, latitude: -22.9, longitude: -43.2, velocidadeKmh: 18, rumo: 90, timestampMs: 1_700_000_000_000, direcao: 1, ...extra
});

describe("GTFS-RT agrupado por linha", () => {
  const rotas = { R1: "371", R2: "457", R3: "371" };
  const texto = agruparGtfsRt([posicao("A1", "R1"), posicao("B1", "R2", { velocidadeKmh: null, rumo: null, direcao: null }), posicao("A2", "R3"), posicao("X", "SEM")], rotas, 123);

  it("devolve so as linhas pedidas, juntando as rotas da mesma linha", () => {
    const { obtidaEm, porLinha } = lerGtfsRtAgrupado(texto, ["371"]);
    expect(obtidaEm).toBe(123);
    expect([...porLinha.keys()]).toEqual(["371"]);
    expect(porLinha.get("371")!.map((p) => p.prefixo)).toEqual(["A1", "A2"]);
  });

  it("preserva os campos, inclusive os nulos", () => {
    const [b] = lerGtfsRtAgrupado(texto, ["457"]).porLinha.get("457")!;
    expect(b).toEqual({ ...posicao("B1", ""), velocidadeKmh: null, rumo: null, direcao: null });
    const [a] = lerGtfsRtAgrupado(texto, ["371"]).porLinha.get("371")!;
    expect(a).toEqual(posicao("A1", ""));
  });

  it("ignora rota fora da tabela e linha que nao existe, sem cair no prototipo", () => {
    const { porLinha } = lerGtfsRtAgrupado(texto, ["999", "__proto__", "constructor"]);
    expect(porLinha.size).toBe(0);
  });

  it("recusa texto sem cabecalho ou de outra versao", () => {
    expect(() => lerGtfsRtAgrupado("lixo", ["371"])).toThrow(/invalido/);
    expect(() => lerGtfsRtAgrupado(`{"v":2,"obtidaEm":1,"indice":{}}\n`, ["371"])).toThrow(/versao/);
  });

  it("linhas com caracteres fora do ASCII nao desalinham as fatias", () => {
    const outro = agruparGtfsRt([posicao("Ç1", "R1"), posicao("B2", "R2")], rotas, 1);
    expect(lerGtfsRtAgrupado(outro, ["457"]).porLinha.get("457")![0].prefixo).toBe("B2");
  });
});
