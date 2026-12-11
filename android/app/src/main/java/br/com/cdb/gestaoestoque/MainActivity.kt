package br.com.cdb.gestaoestoque

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import br.com.cdb.gestaoestoque.ui.Navegacao
import br.com.cdb.gestaoestoque.ui.TemaGestao

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val dependencias = (application as GestaoApp).dependencias
        setContent { TemaGestao { Navegacao(dependencias) } }
    }
}
