package com.whoiswei.bushinailong.capture;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** Private, per-capture authority/receipt in system_server; callable only by the publishing UID. */
public final class CapturePublication {
    private static final String DESCRIPTOR = "com.whoiswei.bushinailong.supercapture.Publication";
    private static final int AUTHORIZE = IBinder.FIRST_CALL_TRANSACTION;
    private static final int OUTCOME = AUTHORIZE + 1;
    private CapturePublication() {}

    public static boolean authorize(IBinder authority) throws RemoteException { return request(authority, AUTHORIZE) == 1; }
    public static int outcome(IBinder authority) throws RemoteException {
        int result = request(authority, OUTCOME);
        return result == PublicationReceipt.COPIED || result == PublicationReceipt.REJECTED ? result : PublicationReceipt.UNKNOWN;
    }
    private static int request(IBinder authority, int operation) throws RemoteException {
        if (authority == null) throw new SecurityException("Missing system capture authority");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (!authority.transact(operation, data, reply, 0)) throw new RemoteException("Unsupported capture authority");
            reply.readException(); return reply.readInt();
        } finally { reply.recycle(); data.recycle(); }
    }

    public abstract static class Authority extends Binder {
        private final int publisherUid;
        protected Authority(int publisherUid) { this.publisherUid = publisherUid; }
        protected abstract boolean authorize();
        protected abstract int outcome();
        @Override protected final boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (reply == null) return false; // This private protocol requires an acknowledged, synchronous call.
            if (code == IBinder.INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            if (code != AUTHORIZE && code != OUTCOME) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            if (Binder.getCallingUid() != publisherUid) throw new SecurityException("Wrong capture publisher UID");
            long identity = Binder.clearCallingIdentity();
            try {
                int result = code == AUTHORIZE ? (authorize() ? 1 : 0) : outcome();
                reply.writeNoException(); reply.writeInt(result); return true;
            } finally { Binder.restoreCallingIdentity(identity); }
        }
    }
}
