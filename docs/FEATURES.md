# FEATURES.md — Conceito e funcionalidades

> App e repositório: **Akasha** (a pasta local do projeto ainda se chama `Alexandria`).
> Detalhes técnicos (pastas, arquivos e fluxos): [`ARCHITECTURE.md`](ARCHITECTURE.md).

---

## 1. Conceito

**Uma estante pessoal de HQs, mangás e livros que abre na hora, funciona sem internet e acompanha
você entre o celular e o computador.**

Seus arquivos continuam onde já estão — numa pasta do **Google Drive** ou numa **pasta do aparelho**.
O app organiza essa pasta como uma biblioteca de verdade (editoras, séries, edições, capas e sinopses),
oferece leitores nativos feitos para cada tipo de obra e guarda seu progresso, marcações e favoritos na
sua conta, para continuar do mesmo ponto no Android ou na versão Web/PC.

### Princípios

- **Abrir na hora, sempre.** A biblioteca vem do próprio aparelho; a internet só é usada para atualizar,
  baixar ou sincronizar. Nunca volta para a tela de configuração à toa.
- **Offline de verdade.** Edições baixadas ficam guardadas de forma privada e criptografada; ler, anotar e
  favoritar funcionam sem conexão e sincronizam depois.
- **Seus arquivos, sua organização.** Sem loja nem catálogo próprio: a estrutura de pastas é a biblioteca.
- **Dois mundos separados.** HQs & Mangás e Livros são módulos independentes, cada um com sua pasta, telas e leitor.
- **Leitura confortável.** Leitor de páginas para quadrinhos e leitor de texto ajustável para livros.
- **Só dados reais.** Estatísticas, destaques e progresso vêm da sua leitura — nada inventado.

### Para quem

Quem tem uma coleção própria de quadrinhos e e-books em arquivos (CBZ, CBR, PDF, EPUB, MOBI…) e quer lê-la
com conforto no celular, com a mesma conta e o mesmo progresso no computador.

---

## 2. Primeiros passos

| Etapa | O que acontece |
|---|---|
| **Abertura** | Animação da marca e carregamento rápido da biblioteca salva no aparelho. |
| **Login** | Conta do Supabase (a mesma do app Web). A sessão fica salva; sem internet, entra em modo offline. |
| **Escolha do módulo** | **HQs & Mangás** ou **Livros**. Dá para trocar depois pelo avatar, sem sair da conta. |
| **Pasta da biblioteca** | Link de uma pasta do **Google Drive** ou uma **pasta do aparelho**. Uma pasta para cada módulo. Se você já configurou em outro aparelho, a pasta do Drive é recuperada da conta automaticamente. |

Estruturas de pasta aceitas: `Editora > Série > Edições` ou `Série > Edições`. Arquivos soltos viram uma
série própria.

**Formatos:** HQs — CBZ, ZIP, CBR, RAR (RAR4), PDF · Livros — EPUB, MOBI, AZW/AZW3 (sem DRM), PRC, FB2,
PDF, DJVU.

---

## 3. Biblioteca

### Início
- **Continuar lendo**: as últimas edições abertas com o progresso.
- **Destaque da semana**: uma série da sua biblioteca, escolhida de forma fixa durante a semana.
- **Editoras**, **mais lidas** e **atividade dos últimos 7 dias** (edições abertas e concluídas).
- Avatar com menu: Perfil, Downloads, trocar de módulo e sair.

### Séries
- Grade com capa, nome e número de edições; carregamento com esqueleto animado.
- Selos de **baixada** e **lida** nos cards.

### Detalhes da série
- Capa, editora, tipo, status, gêneros, autores, período e **sinopse** (gerada por IA quando falta).
- Botão para **continuar/começar** a próxima edição não lida.
- Lista de edições com progresso e filtros **Todas / Não lidas / Offline**.
- **Baixar** uma edição, **Baixar tudo**, cancelar ou remover download.
- **Favoritar** (adiciona à Coleção).
- **Trocar a capa**: toque na capa ou no ícone de imagem (ver seção 6).
- Regerar sinopse/metadados.

### Explorar
- Editoras da biblioteca e a página de cada editora, com estatísticas e as séries dela.
- Ordenação (A–Z, mais edições, lidas recentemente) e filtros (todas, em andamento, não iniciadas, concluídas).

### Coleção
- Suas séries favoritas, sincronizadas com o app Web.

### Leitor (aba)
- Atalho para tudo que está em andamento.

### Atualizar
- O botão "Atualizar" busca na pasta só o que mudou (novos e removidos), sem perder favoritos, capas,
  sinopses ou progresso. Também roda sozinho a cada 12 horas quando há internet.

---

## 4. Leitor de HQs e mangás (CBZ, CBR, PDF, DJVU)

- **Modos de leitura**: HQ (esquerda → direita), **Mangá** (direita → esquerda) e **Webtoon** (rolagem vertical contínua).
- **Pinça para zoom**, **duplo toque** inteligente e arrastar a página ampliada.
- Toque nas laterais vira a página; toque no centro mostra/esconde os controles (modo imersivo).
- **Slider de páginas**, brilho próprio do leitor, tela sempre ligada.
- Hora, % lido e bateria no painel.
- **Marcador e nota por página**, lista de marcadores e notas.
- Favoritar a série direto do leitor.
- Pré-carrega as páginas vizinhas para virar sem espera.
- O progresso é salvo a cada página; a edição conta como lida a partir de 98 %.

---

## 5. Leitor de livros (EPUB, MOBI, AZW3, PRC, FB2)

Texto que se ajusta à tela (refluível), com controle completo de aparência.

### 5.1 Tipografia e aparência do texto
- **Fontes**: padrão do livro; serifadas **Literata**, **Lora**, **Merriweather** e a serif do sistema;
  sem serifa **Noto Sans** e a sans do sistema; acessibilidade **OpenDyslexic**, **Lexend** e
  **Atkinson Hyperlegible**. Fontes externas são baixadas na primeira escolha e ficam salvas para ler offline.
- **Tamanho** (60–250 %) e **espessura** (do livro, leve a negrito).
- **Espaçamento**: entrelinhas (até 2,5×), entre parágrafos, entre palavras e entre letras.
- **Alinhamento**: do livro, esquerda, justificado ou centro; **hifenização** opcional.

### 5.2 Temas, cores e brilho
- **Temas**: Claro, Marfim, Sépia, Cinza suave, Cinza escuro, Escuro e Preto (AMOLED).
- **Brilho** no app (automático ou manual).
- **Temas salvos**: **Dia**, **Noite** e **Baixa visão** — aplicam tema, fonte, tamanho, espessura,
  entrelinhas e brilho de uma vez; dá para regravar cada um com a aparência atual.

### 5.3 Layout e navegação
- **Páginas** (virar) ou **rolagem contínua** — troca rápida no painel. Na rolagem, ao chegar ao fim do
  capítulo, continuar puxando abre o próximo (e puxar no início volta ao anterior).
- **Margens** laterais e verticais ajustáveis.
- **Uma ou duas colunas** (automático em telas grandes na horizontal).
- **Sentido de leitura**: do livro, esquerda → direita ou direita → esquerda.
- **Trava de orientação** (livre, retrato, paisagem) e **animação** de virada liga/desliga.
- **Virar página** por toque nas laterais, deslizar, **botões de volume** (opcional) ou **teclado**
  (setas, Page Up/Down, espaço).
- **Rodapé** com capítulo, página do capítulo, % do livro, **hora** e **bateria** — cada item pode ser ocultado.
- **Slider do livro inteiro** e botões de capítulo anterior/próximo.
- **Sumário** com níveis e salto direto para o capítulo.

### 5.4 Anotações e busca
- Ao selecionar um trecho, o menu oferece **Destacar**, **Nota**, **Significado** e **Traduzir** (além de Copiar).
- **Destaques** em 5 cores (amarelo, verde, azul, rosa, roxo); tocar num destaque permite mudar a cor,
  escrever/editar a nota, consultar, copiar ou excluir.
- **Marcadores** de página.
- Painel **Sumário · Marcadores · Destaques**, com salto para cada ponto.
- **Busca** de palavras ou frases no livro inteiro, sem diferenciar maiúsculas e acentos, com trecho de contexto.
- Tudo sincroniza com a conta.

### 5.5 Dicionário e tradução
- **Significado** e **tradução** do trecho selecionado em um painel compacto sobre a leitura, usando o Google.
- Idioma de destino escolhido no próprio painel (português, inglês, espanhol, francês, italiano, alemão,
  japonês, chinês).
- **Só online**: sem conexão aparece um aviso discreto; se o Google limitar as consultas, aparece o aviso e
  "Tentar de novo".
- **Salvar como nota**: guarda o significado ou a tradução ligado ao trecho (vira um destaque com nota).
- Sempre há atalho para **abrir no Google** ou no **Google Tradutor** no navegador.

### 5.6 Posição e progresso
- Reabre exatamente onde você parou neste aparelho.
- Em outro aparelho (ou no Web), retoma pela proporção do livro (páginas "virtuais" de ~1500 caracteres).

---

## 6. Capas

- **Automáticas**:
  - **HQs**: a primeira imagem do arquivo, lida do Drive em poucos trechos, sem baixar a edição inteira.
  - **Livros**: busca na internet por título e autor (Apple Books, Google Books, Open Library); se não
    achar, usa a primeira página.
- **Escolher a capa**: na série, um pop-up mostra os resultados das três fontes em grade para você escolher.
  - O termo de busca aparece e pode ser editado (por exemplo, tirar o volume ou usar o título original).
  - Sem resultados, mostra como buscou, qual fonte falhou e dicas de como ajustar a busca.
  - Também dá para usar a **primeira página** do arquivo.
- As capas ficam salvas no aparelho e continuam aparecendo offline.
- No **Perfil**: buscar capas que faltam e rebuscar as capas de todos os livros.

---

## 7. Sinopses e metadados com IA

- Título limpo, autores, período, status, gêneros e sinopse em português para cada série.
- Primeiro procura no aparelho, depois na conta; só pede à IA (Groq) quando não existe em nenhum dos dois.
  O que a IA gera é salvo para todos os aparelhos.
- Consultas em fila, com espera e novas tentativas automáticas se a IA limitar o uso.
- Erros aparecem como mensagens claras, com "Tentar de novo".
- No Perfil: pesquisar de uma vez os metadados que faltam.

---

## 8. Offline e downloads

- **Baixar** edições para ler sem internet: um download por vez, com notificação de progresso, retomada
  automática e opção de **baixar só no Wi‑Fi**.
- Os arquivos ficam guardados de forma **privada e criptografada** no app (não aparecem na galeria nem
  para outros apps).
- Tela **Downloads**:
  - fila com velocidade, cancelar e remover;
  - edições salvas, abrir e tentar de novo;
  - gráfico de uso de espaço e limpeza do cache temporário.
- Falta de espaço é avisada sem perder o que já foi baixado.

---

## 9. Calendário de leituras e "Resetar leitura"

### Calendário de leituras
Registro automático de tudo que você lê no app (cada módulo tem o seu):

- **Cada leitura**: dia em que começou, dia em que terminou, **em quantos dias** leu e o **tempo de leitura** (só o tempo com o leitor aberto; pausas longas não contam). Reler cria um novo registro.
- **Resumo do ano**: livros/edições concluídos, tempo total lendo, dias com leitura, **sequência de dias seguidos** (atual e recorde), média de dias por leitura, páginas e a leitura mais rápida.
- **Concluídos por mês** em barras; toque num mês para abri-lo.
- **Calendário do mês**: cada dia colorido pelo tempo de leitura e um ponto verde nos dias em que você terminou algo. Toque no dia para ver o que leu, quanto tempo e o que concluiu.
- **Lendo agora** e **Concluídos no ano**, com capa e datas.
- **Editar** as datas de início/fim de uma leitura ou **remover** do calendário.
- Acesso: menu do avatar, card "Últimos 7 dias" do Início e Perfil. Sincroniza entre aparelhos (o tempo de dois aparelhos é somado).

### Resetar leitura
- Volta uma edição para **não lida** (página 1), aqui, nos outros aparelhos e no app Web.
- Disponível no menu ⋮ de cada edição na série, em "Resetar leitura da série" (todas as edições) e no menu do leitor de HQ.
- Pede confirmação. Leituras já concluídas continuam no calendário.

---

## 10. Sincronização entre aparelhos

| O quê | Onde |
|---|---|
| Pastas da biblioteca (Drive) | conta (Supabase) |
| Progresso de leitura | conta — compartilhado com o app Web |
| Coleção / favoritos | conta — compartilhado com o app Web |
| Marcadores, notas e destaques | conta |
| Sinopses e metadados | conta |
| Calendário de leituras (leituras, tempo por dia) | conta |

- Tudo é gravado primeiro no aparelho e enviado quando houver internet (alguns segundos depois da última
  mudança, ou assim que a conexão voltar).
- Em conflito, vale a alteração mais recente.

---

## 11. Perfil

- Estatísticas de leitura e atalho para o calendário de leituras.
- Armazenamento e atalho para downloads.
- Alterar pastas.
- Buscar capas e metadados.
- Modo de leitura padrão das HQs e baixar só no Wi‑Fi.
- Trocar de módulo e encerrar a sessão no aparelho.

---

## 12. Privacidade e segurança

- Arquivos baixados são criptografados com uma chave guardada no sistema seguro do Android.
- O leitor de livros não carrega nada de fora do livro: imagens, scripts ou rastreadores externos são bloqueados.
- O que sai do aparelho: os dados da sua conta no Supabase, as consultas que você pede (capas, significado,
  tradução, sinopses por IA) e os acessos à sua pasta do Drive.

---

## 13. Limitações atuais

- **CBR** só no formato RAR4. RAR5 precisa ser convertido para CBZ.
- **AZW/AZW3 com DRM** da Amazon não abrem.
- **MOBI, AZW3 e FB2** perdem a formatação original do livro (tabelas, links internos e estilos próprios).
  O texto, os negritos/itálicos, as imagens e o sumário são mantidos.
- **PDF e DJVU** são de layout fixo: abrem no leitor de páginas (com zoom), sem ajustes de fonte.
- **Significado e tradução** dependem de um serviço público do Google que pode limitar o uso.
- **Ler muitas capas seguidas do Drive** pode fazer o Google bloquear a rede por algumas horas. O app reduz
  as leituras ao mínimo e para quando isso acontece.
- Na rolagem contínua há uma pequena pausa na troca de capítulo.
