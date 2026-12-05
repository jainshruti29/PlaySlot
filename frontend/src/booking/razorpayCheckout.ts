interface CheckoutOptions {
  key: string;
  order_id: string;
  amount: number;
  currency: 'INR';
  name: string;
  handler: () => void;
  modal: { ondismiss: () => void };
  retry: { enabled: boolean };
}

interface CheckoutInstance {
  open(): void;
  close(): void;
  on(event: 'payment.failed', callback: () => void): void;
}

type CheckoutConstructor = new (options: CheckoutOptions) => CheckoutInstance;
let loading: Promise<CheckoutConstructor> | undefined;

function constructor() {
  return (window as Window & { Razorpay?: CheckoutConstructor }).Razorpay;
}

export function loadRazorpay() {
  const existing = constructor();
  if (existing) return Promise.resolve(existing);
  if (loading) return loading;
  loading = new Promise<CheckoutConstructor>((resolve, reject) => {
    const script = document.createElement('script');
    const fail = () => {
      window.clearTimeout(timer);
      script.remove();
      loading = undefined;
      reject(new Error('Checkout script unavailable.'));
    };
    const timer = window.setTimeout(fail, 15000);
    script.src = 'https://checkout.razorpay.com/v1/checkout.js';
    script.async = true;
    script.onload = () => {
      const sdk = constructor();
      if (!sdk) {
        fail();
        return;
      }
      window.clearTimeout(timer);
      resolve(sdk);
    };
    script.onerror = fail;
    document.head.append(script);
  });
  return loading;
}
