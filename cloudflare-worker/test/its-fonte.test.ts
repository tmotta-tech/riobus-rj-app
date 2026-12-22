import { describe, expect, it } from "vitest";
import { ColetorIts, ErroIts, juntarIts, proximaMarca, urlIts, type DependenciasIts, type UsoIts } from "../src/its-fonte";
import { parseItsPayload, type Veiculo } from "../src/vehicle-parser";

const AGORA = Date.parse("2026-11-04T14:00:10Z");

function registro(campos: Record<string, unknown> = {}) {
  return {
    id_veiculo: "B1", servico: "361", sentido: "ida", latitude: -22.9, longitude: -43.2,
    velocidade: 20, direcao: 90, datetime: "2026-11-04T14:00:00Z",
    datetime_envio: "2026-11-04T14:00:01Z", datetime_servidor: "2026-11-04T14:00:02Z", ...campos
  };
}
const corpo = (...itens: unknown[]) => JSON.stringify({ minuto_utc: "x", data: itens, next_cursor: null });

function onibus(prefixo: string, gps: string, latitude = -22.9): Veiculo {
  return {
    prefixo, latitude, longitude: -43.2, velocidadeKmh: 20, timestampMs: Date.parse(gps),
    linhaCodigo: "361", sentido: "I", direcaoGraus: null, fonte: "SPPO"
  };
}

describe("parseItsPayload", () => {
  it("traduz o sentido para as letras que o app conhece", () => {
    const itens = [
      registro({ id_veiculo: "A", sentido: "ida" }),
      registro({ id_veiculo: "B", sentido: "volta" }),
      registro({ id_veiculo: "C", sentido: "circular" })
    ];
    const veiculos = parseItsPayload([corpo(...itens)], ["361"], AGORA)!.veiculos;
    expect(veiculos.map((v) => [v.prefixo, v.sentido, v.fonte])).toEqual([["A", "I", "SPPO"], ["B", "V", "SPPO"], ["C", "C", "SPPO"]]);
  });

  it("fica com a posicao mais nova entre os dois minutos", () => {
    const anterior = corpo(registro({ datetime: "2026-11-04T13:59:50Z", latitude: -22.8 }));
    const atual = corpo(registro({ datetime: "2026-11-04T14:00:05Z", latitude: -22.7 }));
    expect(parseItsPayload([atual, anterior], ["361"], AGORA)!.veiculos[0].latitude).toBe(-22.7);
  });

  it("nao deixa relogio adiantado esconder a posicao certa", () => {
    const itens = [registro({ datetime: "2026-11-04T17:00:00Z", latitude: -22.8 }), registro({ latitude: -22.7 })];
    expect(parseItsPayload([corpo(...itens)], ["361"], AGORA)!.veiculos.map((v) => v.latitude)).toEqual([-22.7]);
  });

  it("aplica as regras da SPPO: sentido, coordenada, idade e linha", () => {
    const itens = [
      registro({ id_veiculo: "OK" }),
      registro({ id_veiculo: "GARAGEM", sentido: "" }),
      registro({ id_veiculo: "FORA", latitude: 10 }),
      registro({ id_veiculo: "VELHO", datetime: "2026-11-04T13:00:00Z" }),
      registro({ id_veiculo: "OUTRA", servico: "999" })
    ];
    expect(parseItsPayload([corpo(...itens)], ["361"], AGORA)!.veiculos.map((v) => v.prefixo)).toEqual(["OK"]);
  });

  // Regras medidas na SPPO em agosto de 2026 e que valem igual para a ITS.
  it("vale o servico do sinal mais novo; no empate de GPS, o envio, o servidor e a ordem desempatam", () => {
    const antes = { servico: "979", datetime: "2026-11-04T13:59:00Z", datetime_envio: null, datetime_servidor: null };
    const depois = { ...antes, servico: "779" };
    for (const [a, b] of [
      [antes, { ...depois, datetime: "2026-11-04T14:00:00Z" }],
      [{ ...antes, datetime_envio: "2026-11-04T13:59:01Z" }, { ...depois, datetime_envio: "2026-11-04T13:59:02Z" }],
      [{ ...antes, datetime_servidor: "2026-11-04T13:59:01Z" }, { ...depois, datetime_servidor: "2026-11-04T13:59:02Z" }],
      [antes, depois]
    ]) {
      const { veiculos } = parseItsPayload([corpo(registro(a), registro(b))], ["779", "979"], AGORA)!;
      expect(veiculos.map((v) => v.linhaCodigo)).toEqual(["779"]);
    }
  });

  it("sinal mais novo com coordenada invalida nao ressuscita a linha anterior", () => {
    const itens = [registro({ servico: "979", datetime: "2026-11-04T13:59:00Z" }), registro({ servico: "779", latitude: null })];
    expect(parseItsPayload([corpo(...itens)], ["779", "979"], AGORA)!.veiculos).toEqual([]);
  });

  it("mantem a linha que nunca informa sentido", () => {
    const itens = [registro({ id_veiculo: "A", sentido: "" }), registro({ id_veiculo: "B", sentido: null })];
    expect(parseItsPayload([corpo(...itens)], ["361"], AGORA)!.veiculos).toHaveLength(2);
  });

  it("marca atrasado e nao reprova a linha por um onibus velho", () => {
    const [veiculo] = parseItsPayload([corpo(registro({ datetime: "2026-11-04T13:50:00Z" }))], ["361"], AGORA)!.veiculos;
    expect(veiculo.atrasado).toBe(true);
  });

  it("so fornecedor ok conta como coleta completa; sem o campo, nao afirma nada", () => {
    const com = (providers_status: unknown) => parseItsPayload([JSON.stringify({ data: [registro()], providers_status })], ["361"], AGORA)!;
    expect(com({ conecta: "ok", zirix: "ok" }).fornecedoresFora).toEqual([]);
    expect(com({ zirix: "error", conecta: "ok", maxtrack: null }).fornecedoresFora).toEqual(["maxtrack", "zirix"]);
    expect(com({ zirix: "error" }).veiculos).toHaveLength(1);
    expect(com(undefined).fornecedoresFora).toEqual([]);
  });

  it("devolve null para formato desconhecido e lista vazia para linha sem onibus", () => {
    expect(parseItsPayload(["<html>erro</html>"], ["361"], AGORA)).toBeNull();
    expect(parseItsPayload([JSON.stringify([registro()])], ["361"], AGORA)).toBeNull();
    expect(parseItsPayload([corpo()], ["361"], AGORA)).toEqual({ veiculos: [], fornecedoresFora: [] });
  });
});

describe("juntarIts", () => {
  it("troca so quando a ITS e mais nova e soma quem faltava", () => {
    const sppo = [onibus("A", "2026-11-04T14:00:00Z", -22.1), onibus("B", "2026-11-04T14:00:05Z", -22.2), onibus("C", "2026-11-04T14:00:05Z", -22.3)];
    const its = [onibus("A", "2026-11-04T14:00:05Z", -22.9), onibus("B", "2026-11-04T14:00:05Z", -22.9), onibus("C", "2026-11-04T14:00:00Z", -22.9), onibus("D", "2026-11-04T14:00:05Z", -22.9)];
    const juntos = juntarIts(sppo, its);
    expect(juntos.veiculos.map((v) => [v.prefixo, v.latitude])).toEqual([["A", -22.9], ["B", -22.2], ["C", -22.3], ["D", -22.9]]);
    expect(juntos).toMatchObject({ maisNovos: 1, novos: 1 });
  });
});

describe("urlIts e marcas", () => {
  it("nao filtra por sistema, para trazer o sistema RIO", () => {
    const url = new URL(urlIts("842", AGORA));
    expect(url.searchParams.get("minuto_utc")).toBe("2026-11-04T14:00:00Z");
    expect(url.searchParams.has("sistema")).toBe(false);
    expect(url.searchParams.get("servico")).toBe("842");
  });

  it("agenda nos segundos 20, 35 e 50", () => {
    const em = (hora: string) => new Date(proximaMarca(Date.parse(`2026-11-04T${hora}Z`))).toISOString().slice(11, 19);
    expect(em("14:00:10")).toBe("14:00:20");
    expect(em("14:00:20")).toBe("14:00:35");
    expect(em("14:00:49")).toBe("14:00:50");
    expect(em("14:00:50")).toBe("14:01:20");
  });
});

/** Coletor com relogio manual; `chamadas` guarda linha e minuto de cada busca. */
function montar(opcoes: { uso?: UsoIts; buscar?: (url: string, n: number) => Promise<string>; esperaNova?: Promise<void> } = {}) {
  const estado = {
    agora: Date.parse("2026-11-04T14:00:25Z"),
    chamadas: [] as Array<{ linha: string; minuto: string }>,
    alarmes: [] as number[],
    eventos: [] as Array<Record<string, unknown>>,
    uso: opcoes.uso,
    simultaneas: 0,
    picoSimultaneas: 0,
    permitido: true,
    total: 0,
    vivoPor: 0
  };
  const deps: DependenciasIts = {
    agora: () => estado.agora,
    buscar: async (url) => {
      const u = new URL(url);
      const linha = u.searchParams.get("servico")!;
      estado.chamadas.push({ linha, minuto: u.searchParams.get("minuto_utc")!.slice(11, 16) });
      const numero = ++estado.total;
      estado.simultaneas++;
      estado.picoSimultaneas = Math.max(estado.picoSimultaneas, estado.simultaneas);
      try {
        await Promise.resolve();
        if (opcoes.buscar) return await opcoes.buscar(url, numero);
        return corpo(registro({ id_veiculo: `${linha}-1`, servico: linha, datetime: new Date(estado.agora - 10_000).toISOString() }));
      } finally {
        estado.simultaneas--;
      }
    },
    agendar: async (quando) => { estado.alarmes.push(quando); },
    manterVivo: (ms) => { estado.vivoPor = ms; },
    dormir: async () => undefined,
    prazoDaResposta: () => opcoes.esperaNova ?? new Promise(() => undefined),
    permitido: async () => estado.permitido,
    lerUso: async () => estado.uso,
    gravarUso: async (uso) => { estado.uso = uso; },
    registrar: (evento) => { estado.eventos.push(evento); }
  };
  const em = (hora: string) => { estado.agora = Date.parse(`2026-11-04T${hora}Z`); };
  return { coletor: new ColetorIts(deps), estado, em };
}

describe("ColetorIts", () => {
  it("le a linha nova de imediato e devolve o onibus na mesma consulta", async () => {
    const { coletor, estado } = montar();
    const veiculos = await coletor.consultar(["361"]);
    expect(veiculos.map((v) => v.prefixo)).toEqual(["361-1"]);
    expect(estado.chamadas).toEqual([{ linha: "361", minuto: "13:59" }]);
    await coletor.consultar(["361"]);
    expect(estado.chamadas).toHaveLength(1);
  });

  it("antes do segundo 20, a linha nova le o minuto de 2 min atras", async () => {
    const { coletor, estado, em } = montar();
    em("14:00:05");
    await coletor.consultar(["361"]);
    expect(estado.chamadas[0].minuto).toBe("13:58");
  });

  it("a resposta nao espera a ITS alem de 1,5 s, e a coleta segue agendada", async () => {
    const { coletor, estado } = montar({ buscar: () => new Promise(() => undefined), esperaNova: Promise.resolve() });
    expect(await coletor.consultar(["361"])).toEqual([]);
    expect(estado.alarmes).toHaveLength(1);
  });

  it("segue a cadencia: anterior e corrente no segundo 20, so corrente nos outros", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361"]);
    estado.chamadas.length = 0;
    em("14:00:35");
    await coletor.ciclo();
    expect(estado.chamadas).toEqual([{ linha: "361", minuto: "14:00" }]);
    estado.chamadas.length = 0;
    em("14:01:20");
    await coletor.consultar(["361"]);
    await coletor.ciclo();
    expect(estado.chamadas).toEqual([{ linha: "361", minuto: "14:00" }, { linha: "361", minuto: "14:01" }]);
    expect(estado.alarmes.at(-1)).toBe(Date.parse("2026-11-04T14:01:35Z"));
  });

  it("nao chama a ITS nos segundos 0 a 19", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361"]);
    estado.chamadas.length = 0;
    em("14:01:05");
    await coletor.ciclo();
    expect(estado.chamadas).toEqual([]);
    expect(estado.alarmes.at(-1)).toBe(Date.parse("2026-11-04T14:01:20Z"));
  });

  it("sem demanda por 2 min, para de chamar e nao agenda alarme", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361"]);
    const alarmes = estado.alarmes.length;
    estado.chamadas.length = 0;
    em("14:02:35");
    await coletor.ciclo();
    expect(estado.chamadas).toEqual([]);
    expect(estado.alarmes).toHaveLength(alarmes);
  });

  it("segura o objeto na memoria ate depois da proxima marca", async () => {
    const { coletor, estado } = montar();
    await coletor.consultar(["361"]);
    expect(estado.alarmes).toEqual([Date.parse("2026-11-04T14:00:35Z")]);
    expect(estado.vivoPor).toBe(12_000);
  });

  it("consulta depois de parar volta a agendar", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361"]);
    em("14:02:35");
    await coletor.ciclo();
    const alarmes = estado.alarmes.length;
    em("14:05:00");
    await coletor.consultar(["361"]);
    expect(estado.alarmes).toHaveLength(alarmes + 1);
  });

  it("respeita o orcamento e reveza as linhas que ficaram de fora", async () => {
    const { coletor, estado, em } = montar();
    const linhas = Array.from({ length: 20 }, (_, i) => `L${i}`);
    await coletor.consultar(linhas);
    em("14:01:20");
    await coletor.consultar(linhas);
    estado.chamadas.length = 0;
    await coletor.ciclo();
    const noVinte = new Set(estado.chamadas.map((c) => c.linha));
    expect(noVinte.size).toBe(12);
    expect(estado.chamadas).toHaveLength(24);
    estado.chamadas.length = 0;
    em("14:01:35");
    await coletor.ciclo();
    const noTrintaECinco = new Set(estado.chamadas.map((c) => c.linha));
    expect(noTrintaECinco.size).toBe(12);
    expect([...noTrintaECinco].filter((l) => !noVinte.has(l))).toHaveLength(8);
  });

  it("nunca passa de 60 chamadas no mesmo minuto", async () => {
    const { coletor, estado } = montar();
    await coletor.consultar(Array.from({ length: 100 }, (_, i) => `L${i}`));
    expect(estado.chamadas).toHaveLength(60);
  });

  it("nunca faz mais de 3 chamadas ao mesmo tempo", async () => {
    const { coletor, estado } = montar();
    await coletor.consultar(Array.from({ length: 12 }, (_, i) => `L${i}`));
    expect(estado.picoSimultaneas).toBeLessThanOrEqual(3);
    expect(estado.chamadas).toHaveLength(12);
  });

  it("a segunda barreira bloqueia sem contar como falha da ITS", async () => {
    const { coletor, estado } = montar();
    estado.permitido = false;
    await coletor.consultar(["A", "B", "C", "D"]);
    expect(estado.chamadas).toEqual([]);
    expect(estado.eventos.filter((e) => e.evento === "its_parada")).toEqual([]);
  });

  it("para depois de 3 falhas seguidas, testa com uma chamada e aumenta a espera", async () => {
    let fora = true;
    const { coletor, estado, em } = montar({
      buscar: async (url) => {
        if (fora) throw new Error("rede");
        const linha = new URL(url).searchParams.get("servico");
        return corpo(registro({ id_veiculo: `${linha}-1`, servico: linha, datetime: new Date(estado.agora - 10_000).toISOString() }));
      }
    });
    const linhas = ["A", "B", "C", "D", "E"];
    await coletor.consultar(linhas);
    const paradas = () => estado.eventos.filter((e) => e.evento === "its_parada");
    expect(paradas()).toEqual([{ evento: "its_parada", esperaMs: 60_000 }]);
    const antes = estado.chamadas.length;

    em("14:00:50");
    await coletor.ciclo();
    expect(estado.chamadas).toHaveLength(antes);

    em("14:01:35");
    await coletor.consultar(linhas);
    await coletor.ciclo();
    expect(estado.chamadas).toHaveLength(antes + 1);
    expect(paradas().at(-1)).toEqual({ evento: "its_parada", esperaMs: 120_000 });

    fora = false;
    em("14:03:50");
    await coletor.consultar(linhas);
    await coletor.ciclo();
    expect(estado.chamadas).toHaveLength(antes + 2);

    em("14:04:35");
    await coletor.consultar(linhas);
    await coletor.ciclo();
    expect(estado.chamadas).toHaveLength(antes + 2 + linhas.length);
  });

  it("HTTP 429 para na hora e respeita Retry-After", async () => {
    const { coletor, estado } = montar({ buscar: async () => { throw new ErroIts(429, 300_000); } });
    await coletor.consultar(["A"]);
    expect(estado.eventos.filter((e) => e.evento === "its_parada")).toEqual([{ evento: "its_parada", esperaMs: 300_000 }]);
  });

  it("formato desconhecido conta como falha", async () => {
    const { coletor, estado } = montar({ buscar: async () => "<html>erro</html>" });
    await coletor.consultar(["A", "B", "C"]);
    expect(estado.eventos.some((e) => e.evento === "its_parada")).toBe(true);
  });

  it("abaixo de 9 mil GB-s segue chamando (a trava antiga era 6 mil)", async () => {
    const dia = Math.floor(Date.parse("2026-11-04T14:00:25Z") / 86_400_000);
    // 48 mil s x 0,125 GB = 6 mil GB-s.
    const { coletor, estado } = montar({ uso: { dia, ms: 48_000_000 } });
    await coletor.consultar(["361"]);
    expect(estado.chamadas).toHaveLength(1);
    expect(estado.eventos.some((e) => e.evento === "its_trava")).toBe(false);
  });

  it("na trava diaria, nao chama, nao agenda e so volta no dia seguinte", async () => {
    const dia = Math.floor(Date.parse("2026-11-04T14:00:25Z") / 86_400_000);
    // 72 mil s x 0,125 GB = 9 mil GB-s.
    const { coletor, estado } = montar({ uso: { dia, ms: 72_000_000 } });
    expect(await coletor.consultar(["361"])).toEqual([]);
    expect(estado.chamadas).toEqual([]);
    expect(estado.alarmes).toEqual([]);
    expect(estado.eventos.filter((e) => e.evento === "its_trava")).toHaveLength(1);
    estado.agora += 86_400_000;
    await coletor.consultar(["361"]);
    expect(estado.chamadas).toHaveLength(1);
    expect(estado.alarmes).toHaveLength(1);
  });

  it("conta o tempo com demanda e grava o uso", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361"]);
    em("14:00:50");
    await coletor.consultar(["361"]);
    em("14:06:00");
    await coletor.consultar(["361"]);
    expect(estado.uso?.ms).toBe(25_000 + 300_000);
  });

  it("tira o onibus que a ITS parou de trazer depois de 2 min", async () => {
    const { coletor, estado, em } = montar({
      buscar: async (url, n) => {
        const linha = new URL(url).searchParams.get("servico");
        return n === 1 ? corpo(registro({ id_veiculo: "SUMIU", servico: linha, datetime: new Date(estado.agora - 10_000).toISOString() })) : corpo();
      }
    });
    expect((await coletor.consultar(["361"])).map((v) => v.prefixo)).toEqual(["SUMIU"]);
    em("14:02:00");
    expect((await coletor.consultar(["361"])).map((v) => v.prefixo)).toEqual(["SUMIU"]);
    em("14:02:30");
    expect(await coletor.consultar(["361"])).toEqual([]);
  });

  it("os eventos de demanda so tem contagens", async () => {
    const { coletor, estado, em } = montar();
    await coletor.consultar(["361", "133"]);
    em("14:00:35");
    await coletor.ciclo();
    em("14:01:20");
    await coletor.consultar(["361", "133"]);
    await coletor.ciclo();
    const evento = estado.eventos.find((e) => e.evento === "its_demanda")!;
    expect(evento).toMatchObject({ linhasPedidas: 2, linhasForaOrcamento: 0, falhas: 0, parada: false });
    expect(JSON.stringify(evento)).not.toContain("361");
  });
});

describe("ColetorIts: fila, motivos, leitura parcial e cota", () => {
  const corpoDa = (url: string, agora: number, extra: Record<string, unknown> = {}) => {
    const linha = new URL(url).searchParams.get("servico") ?? "BRT";
    return JSON.stringify({
      data: [registro({ id_veiculo: `${linha}-1`, servico: linha, datetime: new Date(agora - 10_000).toISOString() })], next_cursor: null, ...extra
    });
  };
  /** Cada busca espera ate o teste responder. */
  function presas() {
    const pendentes: Array<{ url: string; ok: (texto: string) => void; erro: (erro: unknown) => void }> = [];
    return { pendentes, buscar: (url: string) => new Promise<string>((ok, erro) => { pendentes.push({ url, ok, erro }); }) };
  }
  const respirar = () => new Promise((seguir) => setTimeout(seguir, 0));
  const linhas = Array.from({ length: 10 }, (_, i) => `L${i}`);
  const AVULSA = "https://its/v1?minuto_utc=2026-11-04T14:00:00Z&servico=BRT";

  it("a ITS que para esvazia a fila, e as chamadas que nao sairam devolvem o orcamento", async () => {
    const { pendentes, buscar } = presas();
    const { coletor, estado, em } = montar({ buscar });
    const consulta = coletor.consultar(linhas);
    await respirar();
    expect(pendentes).toHaveLength(3);
    pendentes[0].erro(new ErroIts(429));
    await respirar();
    expect(pendentes).toHaveLength(3);
    expect(coletor.estado()).toMatchObject({ parada: true, chamadasNoMinuto: 3 });
    pendentes.slice(1).forEach(({ erro }) => erro(new Error("rede")));
    expect(await consulta).toEqual([]);
    expect(estado.eventos.filter((e) => e.evento === "its_parada")).toHaveLength(1);

    // A chamada de teste sai mesmo com a ITS parada, sozinha, e religa as outras.
    em("14:01:35");
    const ciclo = coletor.ciclo();
    await respirar();
    expect(pendentes).toHaveLength(4);
    pendentes[3].ok(corpoDa(pendentes[3].url, estado.agora));
    await ciclo;
    expect(coletor.estado().parada).toBe(false);
  });

  it("falha de uma chamada antiga nao derruba a chamada de teste", async () => {
    const { pendentes, buscar } = presas();
    const { coletor, estado, em } = montar({ buscar });
    const consulta = coletor.consultar(["A", "B"]);
    await respirar();
    pendentes[0].erro(new ErroIts(429));
    await respirar();
    em("14:01:35");
    const teste = coletor.chamadaAvulsa(AVULSA, 1, 1);
    await respirar();
    pendentes[1].erro(new Error("rede"));
    await respirar();
    pendentes[2].ok("corpo");
    expect(await teste).toBe("corpo");
    await consulta;
    expect(coletor.estado().parada).toBe(false);
    expect(estado.eventos.filter((e) => e.evento === "its_parada")).toHaveLength(1);
  });

  it("a chamada avulsa (BRT) passa na frente das linhas que ja esperavam", async () => {
    const { pendentes, buscar } = presas();
    const { coletor } = montar({ buscar });
    void coletor.consultar(linhas);
    await respirar();
    void coletor.chamadaAvulsa(AVULSA, 1, 1);
    await respirar();
    expect(pendentes.map(({ url }) => url)).not.toContain(AVULSA);
    pendentes[0].ok(corpo());
    await respirar();
    expect(pendentes[3].url).toBe(AVULSA);
  });

  it("conta o motivo de cada falha, sem a mensagem de erro", async () => {
    const erros = [new ErroIts(503), Object.assign(new Error("https://segredo"), { name: "TimeoutError" })];
    const { coletor, estado, em } = montar({ buscar: async (url, n) => {
      if (n <= 2) throw erros[n - 1];
      return n === 3 ? "<html>" : corpoDa(url, estado.agora);
    } });
    for (const linha of ["A", "B", "C"]) await coletor.consultar([linha]);
    const motivos = { http_503: 1, timeout: 1, json_invalido: 1 };
    expect(coletor.estado().motivosFalha).toEqual(motivos);
    em("14:01:20");
    await coletor.consultar(["A"]);
    expect(estado.eventos.find((e) => e.evento === "its_demanda")).toMatchObject({ falhas: 3, motivos });
    expect(JSON.stringify(estado.eventos)).not.toContain("segredo");
  });

  it("so com o BRT, sem linha nem alarme, o relatorio do minuto tambem sai", async () => {
    const { coletor, estado, em } = montar({ buscar: async () => "<html>" });
    expect(await coletor.chamadaAvulsa(AVULSA, 1, 1, () => null)).toBeNull();
    em("14:01:05");
    await coletor.contarDemandaAvulsa();
    expect(estado.eventos.find((e) => e.evento === "its_demanda")).toMatchObject({ chamadas: 1, motivos: { json_invalido: 1 }, linhasPedidas: 0 });
  });

  it("fornecedor fora: aproveita o que veio e registra a leitura como parcial", async () => {
    let status: Record<string, string> = { conecta: "ok", zirix: "timeout" };
    const { coletor, estado, em } = montar({ buscar: async (url) => corpoDa(url, estado.agora, { providers_status: status }) });
    expect((await coletor.consultar(["361"])).map((v) => v.prefixo)).toEqual(["361-1"]);
    expect(coletor.estado()).toMatchObject({ parada: false, linhasParciais: 1, fornecedoresFora: ["zirix"] });
    status = { conecta: "ok", zirix: "ok" };
    em("14:00:35");
    await coletor.ciclo();
    expect(coletor.estado()).toMatchObject({ linhasParciais: 0, fornecedoresFora: [] });
    em("14:01:20");
    await coletor.ciclo();
    expect(estado.eventos.find((e) => e.evento === "its_demanda")).toMatchObject({ parciais: 1, fornecedoresFora: { zirix: 1 }, falhas: 0 });
  });

  it("grava o uso a cada 60 s e conta o BRT sem linha pedida, no maximo 15 s por consulta", async () => {
    const { coletor, estado, em } = montar();
    await coletor.contarDemandaAvulsa();
    em("14:00:35");
    await coletor.contarDemandaAvulsa();
    expect(estado.uso?.ms).toBe(0);
    em("14:01:30");
    await coletor.contarDemandaAvulsa();
    expect(estado.uso?.ms).toBe(10_000 + 15_000);
  });

  it("BRT e linhas juntos no objeto frio nao zeram o uso ja gravado", async () => {
    const dia = Math.floor(Date.parse("2026-11-04T14:00:25Z") / 86_400_000);
    const { coletor, estado } = montar({ uso: { dia, ms: 72_000_000 } });
    await Promise.all([coletor.contarDemandaAvulsa(), coletor.consultar(["361"])]);
    expect(estado.uso?.ms).toBe(72_000_000);
    expect(estado.chamadas).toEqual([]);
  });
});
