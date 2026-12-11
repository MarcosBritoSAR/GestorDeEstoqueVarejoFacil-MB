package br.com.cdb.gestaoestoque.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import kotlinx.coroutines.launch

@Composable
/** Login com o usuário do Varejo Fácil (as permissões são as do próprio Varejo Fácil). */
fun LoginScreen(dep: Dependencias, titulo: String, onEntrou: () -> Unit) {
    val sessao = dep.sessao
    var url by rememberSaveable { mutableStateOf(sessao.urlApi) }
    var loja by rememberSaveable { mutableStateOf(sessao.lojaId.toString()) }
    var usuario by rememberSaveable { mutableStateOf(sessao.usuario.orEmpty()) }
    var senha by remember { mutableStateOf("") }
    var mostrarSenha by remember { mutableStateOf(false) }
    var lembrarSenha by rememberSaveable { mutableStateOf(true) }
    var mostrarAvancado by rememberSaveable { mutableStateOf(false) }
    var entrando by remember { mutableStateOf(false) }
    var erro by remember { mutableStateOf<String?>(null) }
    val escopo = rememberCoroutineScope()

    fun entrar() {
        val lojaId = loja.trim().toLongOrNull()
        when {
            usuario.isBlank() || senha.isBlank() -> { erro = "Informe usuário e senha."; return }
            lojaId == null -> { erro = "Loja inválida."; return }
        }
        entrando = true
        erro = null
        escopo.launch {
            val resultado = carregar { dep.conta.entrar(url, lojaId!!, usuario.trim(), senha, lembrarSenha) }
            entrando = false
            when (resultado) {
                is Carga.Pronto -> onEntrou()
                is Carga.Erro -> erro = resultado.mensagem
                Carga.Carregando -> Unit
            }
        }
    }

    Scaffold(containerColor = Azul) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Spacer(Modifier.height(32.dp))
            Text(titulo, style = MaterialTheme.typography.headlineMedium, color = Branco, fontWeight = FontWeight.Bold)
            Box(Modifier.padding(vertical = 8.dp).width(56.dp).height(4.dp).background(Amarelo, RoundedCornerShape(2.dp)))
            Text("Entre com seu usuário do Varejo Fácil", style = MaterialTheme.typography.bodyLarge, color = Branco)
            Spacer(Modifier.height(24.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = Branco),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            ) {
                Column(Modifier.padding(20.dp)) {
                    OutlinedTextField(
                        value = usuario,
                        onValueChange = { usuario = it },
                        label = { Text("Usuário") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = senha,
                        onValueChange = { senha = it },
                        label = { Text("Senha") },
                        singleLine = true,
                        visualTransformation = if (mostrarSenha) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (!entrando) entrar() }),
                        trailingIcon = {
                            TextButton(onClick = { mostrarSenha = !mostrarSenha }) { Text(if (mostrarSenha) "Ocultar" else "Mostrar") }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = lembrarSenha, onCheckedChange = { lembrarSenha = it })
                        Text("Lembrar senha neste aparelho (guardada criptografada)", style = MaterialTheme.typography.bodyMedium)
                    }

                    TextButton(onClick = { mostrarAvancado = !mostrarAvancado }) {
                        Text(if (mostrarAvancado) "Ocultar configurações" else "Configurações do sistema")
                    }
                    if (mostrarAvancado) {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("Endereço da API") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = loja,
                            onValueChange = { novo -> loja = novo.filter { it.isDigit() } },
                            label = { Text("Código da loja") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    erro?.let {
                        Spacer(Modifier.height(12.dp))
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }

                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { entrar() },
                        enabled = !entrando,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (entrando) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = Branco, modifier = Modifier.size(22.dp))
                        } else {
                            Text("Entrar")
                        }
                    }
                }
            }
        }
    }
}
