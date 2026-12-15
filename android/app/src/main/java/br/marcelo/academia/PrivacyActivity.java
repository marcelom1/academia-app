package br.marcelo.academia;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

/** Tela que o Android mostra quando a pessoa pergunta por que o Academia quer acessar o Health Connect. */
public class PrivacyActivity extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        TextView t = new TextView(this);
        int p = (int) (24 * getResources().getDisplayMetrics().density);
        t.setPadding(p, p, p, p);
        t.setTextSize(17);
        t.setTextColor(0xFFECECEE);
        t.setText("Academia e o Health Connect\n\n"
            + "O Academia lê a gordura corporal e o metabolismo basal medidos pelo relógio (Samsung Health) "
            + "para mostrar junto com as suas pesagens, e grava no Health Connect o peso que você registra no Academia.\n\n"
            + "Os dados ficam no seu celular e no banco de dados do Academia, que só as contas liberadas acessam. "
            + "Nada é vendido nem enviado para outras empresas.\n\n"
            + "Você pode tirar a permissão quando quiser em Configurações → Health Connect → Academia.");
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(0xFF141517);
        s.addView(t);
        setContentView(s);
    }
}
