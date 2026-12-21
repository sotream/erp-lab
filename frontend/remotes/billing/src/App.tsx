import { Route, Routes } from 'react-router';
import Detail from './Detail';
import List from './List';
import './billing.css';

export default function App() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="invoices/:id" element={<Detail />} />
    </Routes>
  );
}
