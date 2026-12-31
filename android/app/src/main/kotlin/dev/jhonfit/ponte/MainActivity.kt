package dev.jhonfit.ponte

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Tela única: entrar, permitir e sincronizar. */
class MainActivity : ComponentActivity() {
    private lateinit var caixa: LinearLayout
    private val nuvem by lazy { Supabase(this) }
    private val saude by lazy { Saude(this) }
    private val sinc by lazy { Sincronizador(this) }
    private val pedir = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { sincronizar() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val m = (20 * resources.displayMetrics.density).toInt()
        caixa = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(m, m, m, m) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(caixa) })
        desenhar()
        if (nuvem.usuario != null && Saude.disponivel(this)) { Sincronizador.agendar(this); sincronizar() }
    }

    private fun texto(t: String, tamanho: Float = 16f) = TextView(this).apply { text = t; textSize = tamanho; setPadding(0, 12, 0, 12) }.also(caixa::addView)
    private fun botao(t: String, acao: (Button) -> Unit) = Button(this).apply { text = t; setOnClickListener { acao(this) } }.also(caixa::addView)

    private fun desenhar(aviso: String? = null) {
        caixa.removeAllViews()
        texto("Ponte JhonFit", 26f)
        texto("Leva seus treinos e seu peso do JhonFit para o Samsung Health, e traz passos, sono, batimentos e peso de lá. Os dados ficam só na sua conta do JhonFit.")
        when {
            !Saude.disponivel(this) -> texto("Instale ou atualize o app Conexão Saúde (Health Connect) pela Play Store e abra a ponte de novo.")
            nuvem.usuario == null -> telaDeLogin()
            else -> telaPrincipal()
        }
        if (aviso != null) texto(aviso).accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun telaDeLogin() {
        texto("Entre com a mesma conta do JhonFit:")
        val email = EditText(this).apply { hint = "E-mail"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS) }.also(caixa::addView)
        val senha = EditText(this).apply { hint = "Senha"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setAutofillHints(View.AUTOFILL_HINT_PASSWORD) }.also(caixa::addView)
        botao("Entrar") { b ->
            b.isEnabled = false
            lifecycleScope.launch {
                try {
                    nuvem.entrar(email.text.toString().trim(), senha.text.toString())
                    Sincronizador.agendar(this@MainActivity)
                    desenhar(); pedir.launch(saude.permissoesAPedir())
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { b.isEnabled = true; Toast.makeText(this@MainActivity, mensagem(e), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun telaPrincipal() {
        texto("Conta: ${nuvem.email}")
        texto(sinc.ultimoResultado)
        botao("Sincronizar agora") { sincronizar() }
        botao("Permissões de saúde") { pedir.launch(saude.permissoesAPedir()) }
        botao("Sair") { Sincronizador.cancelar(this); nuvem.sair(); desenhar() }
        texto("No Samsung Health, abra Configurações > Health Connect e permita leitura e gravação. A ponte também sincroniza sozinha a cada poucas horas.", 14f)
    }

    private fun sincronizar() {
        if (nuvem.usuario == null) return
        desenhar("Sincronizando…")
        lifecycleScope.launch {
            try {
                val faltam = Saude.PERMISSOES - saude.concedidas()
                sinc.sincronizar(emSegundoPlano = false)
                desenhar(if (faltam.isEmpty()) null else "Faltam ${faltam.size} permissões. Toque em Permissões de saúde para liberar tudo.")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { desenhar(if (nuvem.usuario == null) mensagem(e) else null) }
        }
    }

    private fun mensagem(e: Exception) = if (e is java.io.IOException) "Sem conexão com a internet." else e.message ?: "Algo deu errado."
}
