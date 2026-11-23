package android.app;

import android.content.DialogInterface;
import android.widget.EditText;

public class AlertDialog {
    public static class Builder {
        public Builder(Activity activity) {}
        public Builder setTitle(String title) { return this; }
        public Builder setMessage(String message) { return this; }
        public Builder setItems(String[] items, DialogInterface.OnClickListener listener) { return this; }
        public Builder setSingleChoiceItems(String[] items, int checkedItem, DialogInterface.OnClickListener listener) { return this; }
        public Builder setMultiChoiceItems(String[] items, boolean[] checkedItems, DialogInterface.OnMultiChoiceClickListener listener) { return this; }
        public Builder setPositiveButton(String text, DialogInterface.OnClickListener listener) { return this; }
        public Builder setNegativeButton(String text, DialogInterface.OnClickListener listener) { return this; }
        public Builder setView(EditText view) { return this; }
        public AlertDialog show() { return new AlertDialog(); }
    }
}
