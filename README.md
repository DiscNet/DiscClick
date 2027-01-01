# DiscClick

O DiscClick procura na tela uma imagem escolhida por você, toca no centro dela e mostra um círculo azul no ponto do toque. O reconhecimento funciona no aparelho e dispensa root.

[Baixar o APK para Android ARM64](https://github.com/DiscNet/DiscClick/releases/latest/download/DiscClick.apk) · [Versões e assinaturas](https://github.com/DiscNet/DiscClick/releases) · [Compilações](https://github.com/DiscNet/DiscClick/actions/workflows/android.yml)

<p>
  <img src="docs/interface.png" width="245" alt="Tela inicial do DiscClick com um recorte selecionado e os botões Testar e Iniciar">
  <img src="docs/toque.png" width="245" alt="Círculo azul no centro do ícone da Galeria e controle de pausa e parada">
</p>

Capturas de um teste no emulador Android 12.

## Instalação e primeiro teste

O APK é para Android 8.0 ou superior com sistema ARM64. Cada versão publicada inclui o arquivo SHA-256 para verificar o download.

**Ao migrar da 1.0.0 para a 1.1.0**, guarde a captura original. As compilações usam chaves temporárias diferentes. Desinstale a versão anterior antes de instalar o novo APK. Isso apaga o recorte e os ajustes locais.

1. Toque em **Ativar** na seção Acessibilidade. Nas configurações do Android, escolha **DiscClick**, ative o serviço e volte ao aplicativo.
2. Toque em **Testar**, autorize a captura da **tela inteira** e aguarde sem tocar no alvo. O teste dispensa uma imagem sua. Ele só confirma sucesso quando o Android conclui o gesto e o alvo recebe o toque.
3. Toque em **Escolher imagem**. Selecione uma captura da própria tela, arraste o dedo sobre o objeto, ajuste pelos cantos e toque em **Usar recorte**. Inclua traços bem definidos e pouco fundo. Para um app em modo paisagem, use uma captura nessa orientação.
4. Toque em **Iniciar** e autorize a **tela inteira** novamente. Abra o aplicativo desejado. A busca fica suspensa na prévia do DiscClick.
5. Um círculo azul indica onde o Android concluiu o gesto. Arraste o controle flutuante pelos seis pontos, sem cobrir o alvo. O botão de pausa suspende os toques. O quadrado encerra a captura e deixa um resumo na tela principal.

## Recortes em jogos com interface movimentada

A busca procura a imagem na **tela inteira**, sem restringir a posição. A partir da 1.2.0, também busca escalas entre 40% e 250% da referência, mas não identifica automaticamente um objeto cujos pixels tenham mudado muito.

Para botões de jogos como Roblox, recorte apenas o símbolo constante do botão, eliminando cenário, placar, texto flutuante e indicadores que mudam. Em particular, se a referência inclui o fundo verde e o multiplicador ×2, esses elementos variáveis reduzem a semelhança, mesmo com o botão visível. Marque **Repetir toques** quando o alvo permanece na tela após um toque.

## Se não tocar

Toque no texto da barra flutuante para ver detalhes. Ao encerrar a sessão, confira o número de análises, o pico de semelhança e os toques concluídos.

| O que aparece | O que significa |
| --- | --- |
| Sem barra | Confira se a acessibilidade aparece como **Ativa** e se a captura foi autorizada. Faça o teste interno. |
| Sem quadros | A captura parou de fornecer imagens. O app tenta reconectá-la. Se persistir, pare e inicie outra sessão com a tela inteira. |
| No DiscClick ou Tela do sistema | A busca está suspensa nessa tela. Volte ao aplicativo desejado. |
| 82% de 90% | A primeira porcentagem é a semelhança observada e a segunda é o mínimo. Se o alvo estiver visível, confira o recorte, o tamanho e o fundo antes de baixar o limite. |
| Alvo presente | O alvo continua visível após um toque. Para tocar várias vezes sem esperar que desapareça, habilite **Repetir toques**. |
| Toque cancelado ou Gesto recusado | O gesto não foi concluído. Retire o dedo da tela e verifique o serviço com **Testar**. |
| Sem confirmação | O Android não respondeu ao pedido de toque. A sessão pausa para evitar uma repetição indevida. |
| Círculo azul sem reação | O Android concluiu o gesto. O aplicativo de destino pode ignorá-lo. Confira se o centro do recorte coincide com a área tocável. |

## Ajustes

| Opção | Como funciona |
| --- | --- |
| Semelhança mínima | Começa em 90%. Aumente se houver toques indevidos. Reduza aos poucos se o objeto não for detectado. |
| Repetir toques desativado | Toca uma vez e aguarda a imagem desaparecer antes de tocar de novo. |
| Repetir toques ativado | Permite novos toques na imagem visível após o intervalo de 0,5 a 5 segundos. O tempo de análise também influencia o intervalo real. |
| Trocar imagem | Toque na prévia para escolher outra referência. A lixeira remove o recorte salvo. |

O reconhecimento busca primeiro os tamanhos próximos ao original; se não encontrar uma correspondência, amplia para 40% a 250%. Depois, confirma a posição e as cores nos pixels originais da tela. Um botão que mudou de cor, fonte, posição de ícones internos ou tamanho pode precisar de outro recorte. Se houver várias cópias, apenas uma correspondência é escolhida. Evite encobrir o objeto com o controle. Janelas protegidas pelo sistema podem aparecer em preto na captura.

## Privacidade e controle

- A permissão de acessibilidade permite enviar gestos e exibir o controle. O serviço observa o nome do pacote em mudanças de janela para evitar toques em algumas telas do sistema. Ele não solicita a leitura do conteúdo das janelas.
- O Android solicita autorização de captura a cada sessão. O app não pede acesso à internet, ao microfone ou à galeria inteira. A imagem recortada e os ajustes ficam no armazenamento privado. Os quadros são analisados em memória.
- **Pausar** mantém a sessão de captura aberta. **Parar** encerra a captura e remove os controles. Também é possível parar pela notificação. Desligar a tela encerra a sessão.
- A busca vale para a tela inteira. Pause antes de abrir telas com controles importantes ou dados pessoais.

## Compilação

Use JDK 17, Python 3.12, Android SDK 35 e Build Tools 35.0.0. O projeto inclui o Gradle Wrapper. Configure `ANDROID_HOME` ou `sdk.dir` no arquivo local de propriedades do Android Studio.

```bash
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install -r tests/requirements.txt
python -m unittest discover -s tests -v
./gradlew lintDebug assembleDebug
```

O APK de desenvolvimento sai em `app/build/outputs/apk/debug/app-debug.apk`. Para o emulador x86 de 64 bits, use `./gradlew assembleDebug -Pabi=x86_64`. As dependências instaladas pelo pip são usadas nos testes locais. Os testes em Python cobrem a decisão de toque e um modelo da busca em OpenCV. Para verificar a captura e os gestos reais, use **Testar** no Android e repita a busca em uma segunda janela.

O Kotlin gerencia a interface, a captura por MediaProjection, as matrizes nativas do OpenCV e o envio dos gestos. O módulo Python, integrado pelo Chaquopy, controla a busca em escalas diferentes, combina correlação e diferença de cores, calcula o ponto central e decide quando repetir. Os pixels permanecem na memória nativa durante a comparação.

### Verificação da versão 1.1.0

No emulador Android 12 x86_64, o teste interno confirmou o toque. Em seguida, um recorte do ícone da Galeria abriu o aplicativo na tela inicial. O teste em outra janela começou com o DiscClick na vertical e abriu um app de teste em tela cheia na horizontal (1200 × 540). Com o limite de 90% e a repetição desligada, o mesmo botão “OK” desapareceu entre as apresentações. A janela de destino registrou estes eventos de soltura do toque.

| Tamanho do botão | Centro esperado em pixels | Toque recebido em pixels |
| --- | --- | --- |
| 43 × 29 | (437,5 e 285,5) | (438 e 286) |
| 34 × 23 | (662 e 342,5) | (662 e 342) |
| 52 × 35 | (326 e 131,5) | (326 e 132) |

[Ver o resultado da janela de teste](docs/teste-horizontal.png). Esses testes verificam a captura e a entrega de gestos no emulador. O resultado pode variar em outros aplicativos e aparelhos.

### Distribuição

```bash
./gradlew assembleRelease
./scripts/sign-apk.sh DiscClick.apk
sha256sum -c DiscClick.apk.sha256
```

O script usa um PKCS#12 com alias `discclick` quando as variáveis `DISCCLICK_KEYSTORE_BASE64` e `DISCCLICK_PASSWORD` estão configuradas. Use os segredos do repositório para a assinatura no GitHub Actions e guarde a chave fora do Git. A senha da chave e a do arquivo devem ser iguais.

Sem uma chave configurada, o script gera uma assinatura temporária por compilação. Nesse caso, para instalar outra compilação assinada com uma chave diferente, será necessário desinstalar a anterior, o que apaga o recorte e os ajustes.

O fluxo Android verifica o projeto a cada alteração de código. Na branch principal, um commit cujo título começa com `Release vX.Y.Z` também publica o APK assinado e a soma SHA-256 no GitHub Releases. Mantenha a versão do app no Gradle e a tag de lançamento correspondentes.
