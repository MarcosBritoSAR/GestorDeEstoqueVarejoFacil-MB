package br.com.cdb.gestaoestoque.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Paleta oficial do app. Para mudar as cores, altere SÓ estas três constantes.
// ---------------------------------------------------------------------------
val Azul = Color(0xFF016DD9)
val Branco = Color(0xFFFEFEFE)
val Amarelo = Color(0xFFFAC207)

// Tons de apoio derivados da paleta (fundos suaves e textos legíveis).
private val AzulEscuro = Color(0xFF00325F)      // texto sobre azul claro
private val AzulClaro = Color(0xFFDCEBFB)       // fundo de destaque (preço)
private val AzulSuave = Color(0xFFF0F6FD)       // fundo dos cartões de seção
private val AzulContorno = Color(0xFFC3D6EB)
private val Texto = Color(0xFF1B1F24)
private val TextoSecundario = Color(0xFF55606D)
private val TextoSobreAmarelo = Color(0xFF2B2100) // amarelo exige texto escuro
private val AmareloClaro = Color(0xFFFFF3C4)

private val Paleta = lightColorScheme(
    primary = Azul,
    onPrimary = Branco,
    primaryContainer = AzulClaro,
    onPrimaryContainer = AzulEscuro,
    secondary = Azul,
    onSecondary = Branco,
    secondaryContainer = AzulClaro,
    onSecondaryContainer = AzulEscuro,
    tertiary = Amarelo,
    onTertiary = TextoSobreAmarelo,
    tertiaryContainer = Amarelo,
    onTertiaryContainer = TextoSobreAmarelo,
    background = Branco,
    onBackground = Texto,
    surface = Branco,
    onSurface = Texto,
    surfaceVariant = AzulSuave,
    onSurfaceVariant = TextoSecundario,
    surfaceContainer = AzulSuave,
    surfaceContainerHigh = AzulSuave,
    outline = AzulContorno,
    outlineVariant = AzulContorno,
    inversePrimary = AmareloClaro,
)

/** O app usa sempre a paleta da marca (inclusive com o celular no modo escuro). */
@Composable
fun TemaGestao(conteudo: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Paleta, content = conteudo)
}

/** Barra superior azul com textos e ícones brancos, igual em todas as telas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun coresBarraTopo(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = Azul,
    scrolledContainerColor = Azul,
    titleContentColor = Branco,
    navigationIconContentColor = Branco,
    actionIconContentColor = Branco,
)

/** Botão de texto dentro da barra azul (ex.: "Sair", "Lanterna"). */
@Composable
fun coresBotaoBarra(): ButtonColors = ButtonDefaults.textButtonColors(contentColor = Branco)

/** Botão de ação principal em amarelo (destaque), com texto escuro legível. */
@Composable
fun coresBotaoDestaque(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = Amarelo,
    contentColor = TextoSobreAmarelo,
)
