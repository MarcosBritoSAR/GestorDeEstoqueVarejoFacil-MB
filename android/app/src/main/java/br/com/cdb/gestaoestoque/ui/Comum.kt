package br.com.cdb.gestaoestoque.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.inventario.ServidorException
import kotlinx.coroutines.CancellationException

val Verde = Color(0xFF1B7F3B)
val VerdeClaro = Color(0xFFE3F4E8)
val Vermelho = Color(0xFFB3261E)
val VermelhoClaro = Color(0xFFFCE8E6)
val AmareloSuave = Color(0xFFFFF3C4)

/** Estado de uma consulta exibida na tela. */
sealed interface Carga<out T> {
    data object Carregando : Carga<Nothing>
    data class Pronto<T>(val dado: T) : Carga<T>
    data class Erro(val mensagem: String, val sessaoExpirada: Boolean = false) : Carga<Nothing>
}

suspend fun <T> carregar(bloco: suspend () -> T): Carga<T> =
    try {
        Carga.Pronto(bloco())
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiException) {
        Carga.Erro(e.message ?: "Falha na consulta.", e.sessaoExpirada)
    } catch (e: ServidorException) {
        Carga.Erro(e.message ?: "Falha no servidor do inventário.")
    } catch (e: Exception) {
        Carga.Erro("Erro inesperado: ${e.message ?: e.javaClass.simpleName}")
    }

fun Throwable.mensagemUsuario(): String = when (this) {
    is ApiException, is ServidorException -> message ?: "Falha na comunicação."
    else -> "Erro inesperado: ${message ?: javaClass.simpleName}"
}

@Composable
fun TelaCarregando(texto: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(texto, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun TelaMensagem(
    titulo: String,
    mensagem: String,
    modifier: Modifier = Modifier,
    acaoPrincipal: Pair<String, () -> Unit>? = null,
    acaoSecundaria: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(titulo, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(mensagem, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        acaoPrincipal?.let { (rotulo, acao) ->
            Button(onClick = acao, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { TextoBotao(rotulo) }
        }
        acaoSecundaria?.let { (rotulo, acao) ->
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = acao, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { TextoBotao(rotulo) }
        }
    }
}

/** Erro padrão: sessão expirada leva ao login; outros erros permitem tentar de novo. */
@Composable
fun TelaErro(erro: Carga.Erro, onTentarNovamente: () -> Unit, onEntrar: () -> Unit, modifier: Modifier = Modifier) {
    if (erro.sessaoExpirada) {
        TelaMensagem("Sessão expirada", erro.mensagem, modifier, acaoPrincipal = "Entrar novamente" to onEntrar)
    } else {
        TelaMensagem("Não foi possível carregar", erro.mensagem, modifier, acaoPrincipal = "Tentar novamente" to onTentarNovamente)
    }
}

/** Cartão de seção com título. */
@Composable
fun Secao(titulo: String?, modifier: Modifier = Modifier, fundo: Color = MaterialTheme.colorScheme.surfaceVariant, conteudo: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = fundo)) {
        Column(Modifier.padding(16.dp)) {
            if (titulo != null) {
                Text(titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
            }
            conteudo()
        }
    }
}

@Composable
fun LinhaInfo(rotulo: String, valor: String, destaque: Boolean = false, cor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(rotulo, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            valor,
            style = if (destaque) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
            fontWeight = if (destaque) FontWeight.Bold else FontWeight.SemiBold,
            color = cor,
            textAlign = TextAlign.End,
        )
    }
}

/** Faixa colorida de aviso (sucesso, erro ou atenção). */
@Composable
fun Aviso(texto: String, tipo: TipoAviso, modifier: Modifier = Modifier) {
    val (fundo, cor) = when (tipo) {
        TipoAviso.SUCESSO -> VerdeClaro to Verde
        TipoAviso.ERRO -> VermelhoClaro to Vermelho
        TipoAviso.ATENCAO -> AmareloSuave to Color(0xFF5C4600)
        TipoAviso.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = fundo)) {
        Text(texto, color = cor, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(14.dp))
    }
}

enum class TipoAviso { SUCESSO, ERRO, ATENCAO, INFO }

@Composable
fun BotaoGrande(texto: String, onClick: () -> Unit, modifier: Modifier = Modifier, habilitado: Boolean = true, destaque: Boolean = false, carregando: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = habilitado && !carregando,
        colors = if (destaque) coresBotaoDestaque() else androidx.compose.material3.ButtonDefaults.buttonColors(),
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (carregando) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.height(24.dp).width(24.dp))
        else TextoBotao(texto, negrito = true)
    }
}

/** Texto de botão que nunca é cortado: centraliza, quebra em até 2 linhas e reduz a fonte se precisar. */
@Composable
fun TextoBotao(texto: String, modifier: Modifier = Modifier, negrito: Boolean = false, cor: Color = Color.Unspecified, pequeno: Boolean = false) {
    val base = if (pequeno) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // Fonte proporcional à largura disponível (botões estreitos em telas pequenas).
        val largura = maxWidth.value
        val tamanho = when {
            largura < 90 -> base.fontSize * 0.8f
            largura < 130 -> base.fontSize * 0.9f
            else -> base.fontSize
        }
        Text(
            texto,
            style = base.copy(fontSize = tamanho, lineHeight = tamanho * 1.15f),
            fontWeight = if (negrito) FontWeight.Bold else null,
            color = cor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            softWrap = true,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/**
 * Campo para o código do produto: digitação, leitor de código de barras físico (que "digita"
 * e manda Enter) ou o botão da câmera.
 */
@Composable
fun CampoCodigo(
    valor: String,
    onValor: (String) -> Unit,
    onConfirmar: () -> Unit,
    onCamera: () -> Unit,
    modifier: Modifier = Modifier,
    focoAutomatico: Boolean = false,
    habilitado: Boolean = true,
) {
    val foco = remember { FocusRequester() }
    if (focoAutomatico) LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
    Column(modifier) {
        OutlinedTextField(
            value = valor,
            onValueChange = { novo -> onValor(novo.replace("\n", "").replace("\r", "")) },
            label = { Text("Código de barras ou código do produto") },
            singleLine = true,
            enabled = habilitado,
            textStyle = MaterialTheme.typography.titleLarge,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onConfirmar() }, onDone = { onConfirmar() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(foco)
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onConfirmar(); true } else false
                },
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = onCamera, enabled = habilitado, colors = coresBotaoDestaque(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            TextoBotao("Ler com a câmera", negrito = true)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onConfirmar, enabled = habilitado && valor.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            TextoBotao("Buscar código digitado")
        }
    }
}
