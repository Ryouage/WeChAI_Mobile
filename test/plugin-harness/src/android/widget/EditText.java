package android.widget;

import android.app.Activity;
import android.text.Editable;

public class EditText {
    public EditText(Activity activity) {}
    public void setText(String text) {}
    public void setHint(String hint) {}
    public void setInputType(int type) {}
    public Editable getText() { return new Editable(); }
}
