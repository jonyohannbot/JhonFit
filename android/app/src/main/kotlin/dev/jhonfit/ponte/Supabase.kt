package dev.jhonfit.ponte

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class PrecisaEntrar : Exception("Sua sessão expirou. Entre de novo com seu e-mail e senha.")
class ErroDeServidor(val codigo: Int, mensagem: String) : Exception(mensagem)

/** Login e dados no Supabase. A senha não é guardada, só o token da sessão, na área privada do app. */
class Supabase(context: Context) {
    private val guarda = context.getSharedPreferences("sessao", Context.MODE_PRIVATE)
    val usuario: String? get() = guarda.getString("usuario", null)
    val email: String? get() = guarda.getString("email", null)

    suspend fun entrar(email: String, senha: String) = try {
        salvar(JSONObject(chamar("POST", "/auth/v1/token?grant_type=password", JSONObject().put("email", email).put("password", senha).toString())))
    } catch (e: ErroDeServidor) {
        throw if (e.codigo == 400) Exception("E-mail ou senha incorretos.") else e
    }

    fun sair() = guarda.edit { clear() }

    /** O JSON do app web, ou null se a conta ainda não tem nada na nuvem. */
    suspend fun dadosDoApp(): JSONObject? {
        val linhas = JSONArray(comSessao("GET", "/rest/v1/user_data?select=data&user_id=eq.$usuario"))
        return linhas.optJSONObject(0)?.optJSONObject("data")
    }

    suspend fun gravarSaude(dias: JSONArray) {
        try {
            comSessao("POST", "/rest/v1/health_daily?on_conflict=user_id,day", dias.toString(), "resolution=merge-duplicates,return=minimal")
        } catch (e: ErroDeServidor) {
            throw if (e.codigo == 404) Exception("Falta criar a tabela de saúde: rode supabase/schema.sql no Supabase.") else e
        }
    }

    private suspend fun comSessao(metodo: String, caminho: String, corpo: String? = null, prefer: String? = null): String {
        val token = guarda.getString("acesso", null) ?: throw PrecisaEntrar()
        return try {
            chamar(metodo, caminho, corpo, prefer, token)
        } catch (e: ErroDeServidor) {
            if (e.codigo != 401) throw e
            renovar()
            chamar(metodo, caminho, corpo, prefer, guarda.getString("acesso", null))
        }
    }

    private suspend fun renovar() {
        val refresh = guarda.getString("renovacao", null) ?: throw PrecisaEntrar()
        try {
            salvar(JSONObject(chamar("POST", "/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refresh).toString())))
        } catch (e: ErroDeServidor) {
            if (e.codigo !in 400..403) throw e
            sair(); throw PrecisaEntrar()
        }
    }

    private fun salvar(sessao: JSONObject) = guarda.edit(commit = true) {
        putString("acesso", sessao.getString("access_token"))
        putString("renovacao", sessao.getString("refresh_token"))
        putString("usuario", sessao.getJSONObject("user").getString("id"))
        putString("email", sessao.getJSONObject("user").optString("email"))
    }

    private suspend fun chamar(metodo: String, caminho: String, corpo: String? = null, prefer: String? = null, token: String? = null): String =
        withContext(Dispatchers.IO) {
            val c = URL(BuildConfig.SUPABASE_URL + caminho).openConnection() as HttpURLConnection
            try {
                c.requestMethod = metodo
                c.connectTimeout = 15_000; c.readTimeout = 30_000
                c.setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
                c.setRequestProperty("Content-Type", "application/json")
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (prefer != null) c.setRequestProperty("Prefer", prefer)
                if (corpo != null) { c.doOutput = true; c.outputStream.use { it.write(corpo.toByteArray()) } }
                val codigo = c.responseCode
                val texto = (if (codigo < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (codigo >= 400) throw ErroDeServidor(codigo, "O servidor respondeu com erro $codigo.")
                texto
            } finally { c.disconnect() }
        }
}
