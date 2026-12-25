package com.personal.readpdf.engine;

import android.os.ParcelFileDescriptor;
import com.personal.readpdf.engine.IDocument;

interface IEngine {
    // null if it can't be opened; status[0] says why, see the STATUS_ values
    @nullable IDocument open(in ParcelFileDescriptor file, @nullable String password, out int[] status);
    int pid();
    oneway void stop(); // ends the process
}
