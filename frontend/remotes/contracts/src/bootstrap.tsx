import '@erp/tokens/fonts.css';
import '@erp/tokens/tokens.css';
import '@erp/tokens/base.css';
import { AuthProvider } from '@erp/auth';
import { createRoot } from 'react-dom/client';
import { Navigate, createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import App from './App';

const router = createBrowserRouter([
  { path: '/contracts/*', element: <App /> },
  { path: '*', element: <Navigate to="/contracts" replace /> },
]);

// Standalone only: inside the shell, tokens and the router come from the shell.
createRoot(document.getElementById('root')!).render(
  <AuthProvider>
    <RouterProvider router={router} />
  </AuthProvider>,
);
