export interface ToastMessage { id: number; text: string; error: boolean }
type Listener = (m: ToastMessage) => void;

let listener: Listener | null = null;
let seq = 0;

export const onToast = (l: Listener | null) => {
  listener = l;
};
export const toast = (text: string, error = false) => listener?.({ id: ++seq, text, error });
