import { env } from "cloudflare:workers";
import { afterEach, expect, it, vi } from "vitest";
import { CHAVE_ROTAS_BRT, type RotasBrt } from "../src/base-nova";
import { arquivoGtfsRt } from "./gtfs-rt-amostra";

afterEach(() => { vi.unstubAllGlobals(); });

it("o objeto espelha no KV as rotas do BRT que aprendeu e mostra o estado em /diag/fontes", async () => {
  const segundos = Math.floor(Date.now() / 1_000) - 10;
  vi.stubGlobal("fetch", vi.fn(async (entrada: RequestInfo | URL) => {
    const url = String(entrada);
    if (url.includes("/gtfs/realtime/brt/")) return new Response(arquivoGtfsRt(segundos, { id: "C1", rota: "R51" }, { id: "C2", rota: "SEM" }));
    if (!url.includes("its.mobilidade.rio")) throw new Error("nao esperado");
    return Response.json({
      data: [{ id_veiculo: "C1", servico: "51", sentido: "ida", latitude: -22.9, longitude: -43.3, datetime: new Date(segundos * 1_000).toISOString() }],
      providers_status: { sonda: "ok" }, next_cursor: null
    });
  }));
  const objeto = env.UPSTREAM_COORDINATOR.getByName("teste/espelho-brt");
  const resultado = await objeto.consultarBrtIts(null);
  expect(resultado.veiculos.map((v: { prefixo: string }) => v.prefixo)).toEqual(["C1"]);
  const espelho = await env.CATALOG_STORE.get<RotasBrt>(CHAVE_ROTAS_BRT, "json");
  expect(espelho?.rotas.R51.linha).toBe("51");
  expect((await objeto.estadoFontes()).brt).toMatchObject({ rotas: 1, semTraducao: 1, fornecedoresFora: [] });
});
