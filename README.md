# DiscClick

O DiscClick procura na tela uma imagem escolhida por você, toca no centro dela e mostra um círculo azul no ponto do toque. O reconhecimento funciona no aparelho e dispensa root.

[Baixar o APK para Android ARM64](https://github.com/DiscNet/DiscClick/releases/latest/download/DiscClick.apk) · [Versões e assinaturas](https://github.com/DiscNet/DiscClick/releases) · [Compilações](https://github.com/DiscNet/DiscClick/actions/workflows/android.yml)

<p>
  <img src="docs/interface.png" width="245" alt="Tela inicial do DiscClick com um recorte da Galeria selecionado">
  <img src="docs/toque.png" width="245" alt="Círculo azul no centro do ícone da Galeria e controle de pausa e parada">
</p>

Capturas de um teste no emulador Android 12. O recorte tem 82 × 83 pixels.

## Primeiro uso

1. Faça uma captura da tela em que o objeto aparece. No DiscClick, toque em **Escolher imagem**.
2. Arraste o dedo sobre o objeto para marcar a área. Ajuste pelos cantos e toque em **Usar recorte**. Prefira um recorte pequeno com detalhes e pouco espaço ao redor.
3. Toque em **Ativar** na seção Acessibilidade. Nas configurações do Android, escolha **DiscClick**, ative o serviço e volte ao aplicativo.
4. Toque em **Iniciar** e autorize a captura da **tela inteira**. Abra o aplicativo desejado. A busca fica suspensa enquanto a tela principal do DiscClick está aberta.
5. A cada gesto concluído, um círculo azul aparece sobre a posição tocada. Arraste o controle flutuante pelos seis pontos. Use o botão de pausa para suspender os toques e o quadrado para encerrar a captura.

O APK publicado é para Android 8.0 ou superior com sistema ARM64. Instale somente um arquivo cuja origem você reconheça. Para comparar a integridade do APK, a versão publicada inclui o arquivo de verificação SHA-256.

## Ajustes

| Opção | Como funciona |
| --- | --- |
| Semelhança mínima | Começa em 90%. Aumente se houver toques indevidos. Reduza aos poucos se o objeto não for detectado. |
| Repetir toques desativado | Toca uma vez e aguarda a imagem desaparecer antes de tocar de novo. |
| Repetir toques ativado | Permite novos toques na imagem visível após o intervalo de 0,5 a 5 segundos. O tempo de análise também influencia o intervalo real. |
| Trocar imagem | Toque na prévia para escolher outra referência. A lixeira remove o recorte salvo. |

O reconhecimento compara a aparência visual em três tamanhos, 90%, 100% e 110% do original. Um botão que mudou de cor, fonte, posição de ícones internos ou tamanho pode precisar de outro recorte. Se houver várias cópias, apenas uma correspondência é escolhida. Evite encobrir o objeto com o controle. Janelas protegidas pelo sistema podem aparecer em preto na captura.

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

O APK de desenvolvimento sai em `app/build/outputs/apk/debug/app-debug.apk`. Para o emulador x86 de 64 bits, use `./gradlew assembleDebug -Pabi=x86_64`. As dependências instaladas pelo pip são usadas nos testes locais.

O Kotlin gerencia a interface, a captura por MediaProjection, as matrizes nativas do OpenCV e o envio dos gestos. O módulo Python, integrado pelo Chaquopy, controla a busca em escalas diferentes, combina correlação e diferença de cores, calcula o ponto central e decide quando repetir. Os pixels permanecem na memória nativa durante a comparação.

### Distribuição

```bash
./gradlew assembleRelease
./scripts/sign-apk.sh DiscClick.apk
sha256sum -c DiscClick.apk.sha256
```

O script usa um PKCS#12 com alias `discclick` quando as variáveis `DISCCLICK_KEYSTORE_BASE64` e `DISCCLICK_PASSWORD` estão configuradas. Use os segredos do repositório para a assinatura no GitHub Actions e guarde a chave fora do Git. A senha da chave e a do arquivo devem ser iguais.

Sem uma chave configurada, o script gera uma assinatura temporária por compilação. Nesse caso, para instalar outra compilação assinada com uma chave diferente, será necessário desinstalar a anterior, o que apaga o recorte e os ajustes.

O fluxo Android verifica o projeto a cada alteração de código. Na branch principal, um commit cujo título começa com `Release vX.Y.Z` também publica o APK assinado e a soma SHA-256 no GitHub Releases. Mantenha a versão do app no Gradle e a tag de lançamento correspondentes.
