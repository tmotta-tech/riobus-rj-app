/**
 * Lugar da fonte dos onibus intermunicipais (DETRO).
 *
 * Na build privada, esta fonte tem coleta, catalogo de linhas e tracados proprios. Ela
 * depende de um sistema de terceiros que nao e de dados abertos, por isso nao faz parte
 * deste repositorio. Aqui fica so o contrato: quem pede uma linha do DETRO recebe a fonte
 * marcada como indisponivel, e as outras fontes da mesma resposta seguem normais.
 */
import { respostaJson } from "./comum";
import type { ResultadoFonte } from "./vehicle-parser";

export const AVISO_FONTE_PRIVADA = "DETRO: integracao privada, fora da versao publica";

export async function colherFontePrivada(): Promise<ResultadoFonte> {
  return { fonte: "DETRO", veiculos: [], falhas: [AVISO_FONTE_PRIVADA], estado: "error" };
}

/** Rotas que so existem na build privada (`/catalogo` e `/rotas/detro`). */
export function rotaFontePrivada(): Response {
  return respostaJson({ erro: AVISO_FONTE_PRIVADA }, 501);
}
