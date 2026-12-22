# Privacidade — RioBus RJ

**Última atualização:** 21 de dezembro de 2026

O RioBus RJ é uma prova de conceito, e a build não é distribuída neste repositório. Este
documento descreve o que o código publicado aqui envia e guarda quando você mesmo o compila.

## O que o app não faz

- **Não pede cadastro nem login.** Não há conta, nome, e-mail ou telefone.
- **Não envia sua localização ao servidor.** A permissão é opcional e serve para centralizar
  o mapa no aparelho. O app funciona sem ela.
- **Não usa SDK de publicidade, analytics ou rastreamento.**
- **Não faz backup na nuvem.** `allowBackup` está desativado e as regras de extração excluem
  todo o conteúdo, inclusive na transferência entre aparelhos.

## O que sai do aparelho

### Sem servidor configurado (padrão deste repositório)

O app consulta a API ITS da Prefeitura (`its.mobilidade.rio`) com as **linhas escolhidas** e
nada que identifique a pessoa. Como em qualquer acesso à internet, a Prefeitura vê o endereço
IP da conexão.

### Com um servidor configurado (`RIOBUS_WORKER_URL`)

- **Linhas escolhidas**, para a resposta trazer só elas.
- **Identificador de instalação:** um UUID aleatório, criado na primeira abertura e enviado no
  cabeçalho `X-RioBus-Client`. Serve para limitar o excesso de pedidos por instalação. Não vem
  do IMEI, do Android ID nem da conta Google. Limpar os dados do app gera outro.

Os registros do servidor, combinados, permitem saber quais linhas uma instalação acompanha ao
longo do tempo. Isso é dado pessoal sob a LGPD: quem publicar o próprio servidor é responsável
por ele. A hospedagem (Cloudflare) também vê o endereço IP.

### Mapa

O mapa é o Google Maps SDK, que se conecta aos servidores do Google conforme a política de
privacidade do Google.

## O que fica só no aparelho

Linhas favoritas, tema, intervalo de atualização, avisos de aproximação e os catálogos
baixados ficam no armazenamento privado do app.

Relatórios de fechamento inesperado são gravados **no aparelho** e só saem se você tocar em
"Compartilhar" no aviso da abertura seguinte. Contêm a pilha do erro, a versão do app e o
modelo do aparelho.

## Segurança de rede

Todo o tráfego é HTTPS; o tráfego sem criptografia está bloqueado no `networkSecurityConfig`.

## Contato

Dúvidas podem ser abertas como *issue* neste repositório.
