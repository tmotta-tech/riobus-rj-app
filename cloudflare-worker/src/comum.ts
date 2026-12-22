/** Utilitarios pequenos usados por varias rotas. */
import { resultadoJson } from "./json-framing";

export type SegundoPlano = (tarefa: Promise<unknown>) => void;
export const MAX_TEXTO_COMUM = 2 * 1024 * 1024;
type JsonRecord = Record<string, unknown>;

export function parseLista(raw: string): unknown[] | null {
  const raiz = parseJsonSeguro(raw);
  return Array.isArray(raiz) ? raiz : null;
}

function parseJsonSeguro(raw: string): unknown | null {
  const enquadrado = resultadoJson(raw);
  if (!enquadrado.encontrado || enquadrado.json == null) return null;
  try { return JSON.parse(enquadrado.json) as unknown; }
  catch { return null; }
}

export function objeto(valor: unknown): valor is JsonRecord {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

export function texto(valor: unknown): string {
  return typeof valor === "string" || typeof valor === "number" ? String(valor) : "";
}

export function inteiro(valor: unknown): number {
  const numero = typeof valor === "number" ? valor : Number(valor);
  return Number.isSafeInteger(numero) ? numero : 0;
}

export function mensagemErro(erro: unknown): string {
  return (erro instanceof Error ? erro.message : String(erro)).slice(0, 160);
}

export function respostaJson(
  corpo: unknown,
  status = 200,
  ttl = 0,
  extras?: Record<string, string>
): Response {
  return new Response(JSON.stringify(corpo), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "X-Content-Type-Options": "nosniff",
      ...(ttl > 0 ? { "Cache-Control": `public, max-age=${ttl}` } : {}),
      ...extras
    }
  });
}
