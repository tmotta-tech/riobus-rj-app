export const CLIENT_ID_HEADER = "X-RioBus-Client";

const CLIENT_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const CODIGO_PUBLICO = /^[A-Z0-9._/-]{1,24}$/;
const LIMITE_SPPO = 20;
const LIMITE_BRT = 20;
const LIMITE_DETRO = 20;

export type SelecaoDetro = {
  empresa: number;
  linha: number;
  codigo: string;
};

export type SelecaoVeiculos = {
  sppo: string[];
  brt: string[];
  brtTodos: boolean;
  detro: SelecaoDetro[];
  canonica: string;
};

/**
 * A rede de quem chama, para os limites por origem. Em IPv6 cada casa ou celular
 * recebe um bloco /64 inteiro e pode trocar de endereço à vontade dentro dele:
 * contar o endereço completo deixaria escapar do limite. IPv4 conta inteiro.
 */
export function redeDoCliente(request: Request): string {
  const ip = request.headers.get("CF-Connecting-IP")?.trim().toLowerCase() || "sem-ip";
  if (!ip.includes(":")) return ip;
  const ipv4 = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/.exec(ip);
  if (ipv4) return ipv4[1];
  const [inicio, fim] = ip.split("::");
  const antes = inicio ? inicio.split(":") : [];
  const depois = fim ? fim.split(":") : [];
  const zeros = fim === undefined ? 0 : Math.max(0, 8 - antes.length - depois.length);
  const grupos = [...antes, ...Array<string>(zeros).fill("0"), ...depois];
  return `${grupos.slice(0, 4).map((grupo) => grupo.replace(/^0+(?=.)/, "")).join(":")}::/64`;
}

/**
 * Chaves do limitador de requisições. O id de instalação é escolhido pelo próprio
 * cliente, então sozinho é contornável (basta sortear um UUID por chamada); o balde
 * por IP fecha essa brecha e também separa clientes antigos, que antes dividiam um
 * único balde "legacy" global.
 */
export function chavesLimiteCliente(request: Request): string[] {
  const path = new URL(request.url).pathname;
  const raw = request.headers.get(CLIENT_ID_HEADER)?.trim() ?? "";
  const porIp = `${path}:ip:${redeDoCliente(request)}`;
  return CLIENT_ID.test(raw) ? [`${path}:${raw.toLowerCase()}`, porIp] : [porIp];
}

export function validarSelecao(params: URLSearchParams): SelecaoVeiculos {
  const sppo = listaUnica(params.get("sppo"), ",");
  const brtRaw = (params.get("brt") ?? "").trim();
  const brtTodos = brtRaw.toLowerCase() === "all";
  const brt = brtTodos ? [] : listaUnica(brtRaw, ",");
  const detroRaw = (params.get("detro") ?? "").split(";").map((item) => item.trim()).filter(Boolean);

  if (sppo.length > LIMITE_SPPO) throw new Error(`maximo de ${LIMITE_SPPO} linhas SPPO`);
  if (brt.length > LIMITE_BRT) throw new Error(`maximo de ${LIMITE_BRT} linhas BRT`);
  if (detroRaw.length > LIMITE_DETRO) throw new Error(`maximo de ${LIMITE_DETRO} linhas DETRO`);

  for (const codigo of sppo) {
    if (!CODIGO_PUBLICO.test(codigo)) throw new Error("SPPO inválido");
  }
  for (const codigo of brt) {
    if (!CODIGO_PUBLICO.test(codigo)) throw new Error("BRT inválido");
  }

  const detro = detroRaw.map((item): SelecaoDetro => {
    const partes = item.split(":");
    if (partes.length !== 3 || !/^\d+$/.test(partes[0]) || !/^\d+$/.test(partes[1])) {
      throw new Error("selecao DETRO invalida");
    }
    const codigo = partes[2].trim().toUpperCase();
    if (!codigo || codigo.length > 24) throw new Error("codigo DETRO invalido");
    return { empresa: Number(partes[0]), linha: Number(partes[1]), codigo };
  }).sort((a, b) => a.empresa - b.empresa || a.linha - b.linha || a.codigo.localeCompare(b.codigo));

  const canonica = new URLSearchParams({
    sppo: sppo.join(","),
    brt: brtTodos ? "all" : brt.join(","),
    detro: detro.map((item) => `${item.empresa}:${item.linha}:${item.codigo}`).join(";")
  }).toString();
  return { sppo, brt, brtTodos, detro, canonica };
}

function listaUnica(valor: string | null, separador: string): string[] {
  return [...new Set((valor ?? "").split(separador).map((item) => item.trim().toUpperCase()).filter(Boolean))]
    .sort((a, b) => a.localeCompare(b));
}
