import { describe, expect, it, vi } from "vitest";
import type { TabelaRotas } from "../src/base-nova";
import { TabelaSppo, type DependenciasTabela } from "../src/tabela-rotas";

const AGORA = Date.parse("2026-12-12T20:00:00Z");
const MINUTO = 60_000;
const DIA = 24 * 60 * MINUTO;

type Pagina = { rotas: Record<string, string>; proximo?: string; status?: Record<string, string> } | null | "<html>";
const texto = (pagina: Exclude<Pagina, null>) => pagina === "<html>" ? pagina : JSON.stringify({
  data: Object.entries(pagina.rotas).map(([route_id, servico]) => ({ route_id, servico, velocidade: 20 })),
  next_cursor: pagina.proximo ?? null,
  providers_status: pagina.status ?? { conecta: "ok", zirix: "ok" }
});

function montar(guardada?: TabelaRotas) {
  const relogio = { agora: AGORA };
  const eventos: Array<Record<string, unknown>> = [];
  const tarefas: Array<Promise<unknown>> = [];
  const paginas: Pagina[] = [];
  const lidas: Array<{ comecouEm: number; cursor: string | null }> = [];
  const disco = { tabela: guardada };
  const espelhar = vi.fn(async (_tabela: TabelaRotas) => undefined);
  const deps: DependenciasTabela = {
    agora: () => relogio.agora,
    lerPagina: async (comecouEm, cursor, interpretar) => {
      lidas.push({ comecouEm, cursor });
      const pagina = paginas.shift() ?? null;
      // Como o `ColetorIts`: corpo invalido vira falha, nunca excecao.
      try { return pagina ? interpretar(texto(pagina)) : null; } catch { return null; }
    },
    lerDisco: async () => disco.tabela,
    gravarDisco: async (tabela) => { disco.tabela = structuredClone(tabela); },
    espelhar,
    segundoPlano: (tarefa) => { tarefas.push(tarefa); },
    registrar: (evento) => { eventos.push(evento); }
  };
  const ler = async (tabela: TabelaSppo) => {
    const resultado = await tabela.ler();
    await Promise.all(tarefas.splice(0));
    return resultado;
  };
  return { tabela: new TabelaSppo(deps), relogio, eventos, paginas, lidas, disco, espelhar, ler };
}

describe("TabelaSppo", () => {
  it("junta as paginas do mesmo minuto, grava no disco e espelha no KV", async () => {
    const { tabela, paginas, lidas, disco, espelhar } = montar();
    paginas.push({ rotas: { R1: "371" }, proximo: "c2" }, { rotas: { R2: "457" } });
    const lida = await tabela.atualizar();
    expect(lida).toMatchObject({ rotas: { R1: "371", R2: "457" }, andando: ["371", "457"], lidaEm: AGORA, fornecedoresFora: [] });
    expect(lidas).toEqual([{ comecouEm: AGORA, cursor: null }, { comecouEm: AGORA, cursor: "c2" }]);
    expect(disco.tabela).toEqual(lida);
    expect(espelhar).toHaveBeenCalledWith(lida);
  });

  it("fornecedor fora com HTTP 200: as rotas dele ficam, por ate 7 dias", async () => {
    const { tabela, paginas, relogio, eventos } = montar();
    paginas.push({ rotas: { R1: "371", Z9: "842" } });
    await tabela.atualizar();
    const semZirix = { rotas: { R1: "371" }, status: { conecta: "ok", zirix: "error" } };
    relogio.agora += 60 * MINUTO;
    paginas.push(semZirix);
    const parcial = await tabela.atualizar();
    expect(parcial).toMatchObject({ rotas: { R1: "371", Z9: "842" }, andando: ["371"], fornecedoresFora: ["zirix"], lidaEm: relogio.agora });
    expect(eventos).toContainEqual({ evento: "tabela_rotas_parcial", paginas: 1, inteira: true, rotasLidas: 1, fornecedoresFora: ["zirix"] });
    relogio.agora = AGORA + 8 * DIA;
    paginas.push(semZirix);
    expect((await tabela.atualizar())?.rotas).toEqual({ R1: "371" });
  });

  it("faltou pagina: soma o que veio, sem fingir leitura inteira", async () => {
    const { tabela, paginas, relogio } = montar();
    paginas.push({ rotas: { R1: "371", R2: "457" } });
    await tabela.atualizar();
    relogio.agora += 60 * MINUTO;
    paginas.push({ rotas: { R3: "133" }, proximo: "c2" }, null);
    expect(await tabela.atualizar()).toMatchObject({ rotas: { R1: "371", R2: "457", R3: "133" }, andando: ["371", "457"], lidaEm: AGORA });
  });

  it("leitura horaria que falha e repetida em 5 min, nao antes", async () => {
    const { tabela, paginas, lidas, relogio, ler } = montar();
    paginas.push({ rotas: { R1: "371" } });
    await tabela.atualizar();
    relogio.agora += 60 * MINUTO;
    paginas.push("<html>");
    await tabela.atualizar();
    expect(lidas).toHaveLength(2);
    relogio.agora += 4 * MINUTO;
    expect((await ler(tabela))?.rotas).toEqual({ R1: "371" });
    expect(lidas).toHaveLength(2);
    relogio.agora += MINUTO;
    paginas.push({ rotas: { R1: "371" } });
    await ler(tabela);
    expect(lidas).toHaveLength(3);
    relogio.agora += 10 * MINUTO;
    await ler(tabela);
    expect(lidas).toHaveLength(3);
  });

  it("fornecedor fora por horas: repete em 5, 10, 20 min, sem insistir a cada 5", async () => {
    const { tabela, paginas, lidas, relogio, ler } = montar();
    const leituras: number[] = [];
    for (let minuto = 0; minuto <= 40; minuto += 5) {
      relogio.agora = AGORA + minuto * MINUTO;
      paginas.push({ rotas: { R1: "371" }, status: { zirix: "error" } });
      const antes = lidas.length;
      await ler(tabela);
      if (lidas.length > antes) leituras.push(minuto);
      paginas.length = 0;
    }
    expect(leituras).toEqual([0, 5, 15, 35]);
  });

  it("sem mudanca nas linhas, o KV nao e regravado; falha no KV e refeita", async () => {
    const { tabela, paginas, espelhar, eventos, disco, relogio } = montar();
    espelhar.mockRejectedValueOnce(new Error("KV"));
    for (let hora = 0; hora < 3; hora++) {
      paginas.push({ rotas: { R1: "371" } });
      await tabela.atualizar();
      relogio.agora += 60 * MINUTO;
    }
    expect(espelhar).toHaveBeenCalledTimes(2);
    expect(eventos.filter((e) => e.evento === "tabela_rotas_falhou")).toHaveLength(1);
    // O disco acompanha a hora da ultima leitura, para o reinicio nao parecer tabela velha.
    expect(disco.tabela?.lidaEm).toBe(AGORA + 2 * 60 * MINUTO);
  });

  it("depois de reiniciar, usa a do disco e so chama a ITS se ela estiver vencida", async () => {
    const antiga: TabelaRotas = { rotas: { R1: "371" }, andando: ["371"], lidaEm: AGORA - 30 * MINUTO };
    const recente = montar(antiga);
    expect(await recente.ler(recente.tabela)).toEqual(antiga);
    expect(recente.lidas).toEqual([]);
    const vencida = montar({ ...antiga, lidaEm: AGORA - 2 * 60 * MINUTO });
    vencida.paginas.push({ rotas: { R2: "457" } });
    await vencida.ler(vencida.tabela);
    expect((await vencida.tabela.guardada())?.rotas).toEqual({ R1: "371", R2: "457" });
  });
});
